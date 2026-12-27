package io.github.casjur.distantships.server;

import io.github.casjur.distantships.network.LodModelPayload;
import io.github.casjur.distantships.network.LodPose;
import io.github.casjur.distantships.network.LodPosesPayload;
import io.github.casjur.distantships.network.LodRemovePayload;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import javax.annotation.Nullable;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.phys.Vec3;

/**
 * Knows which models a player has, and sends what is missing or has changed.
 *
 * <p>Most sub-levels are not loaded, so they do not move or change. To keep updates cheap with many sub-levels and
 * players, an update normally only looks at the loaded ones. A full scan, which looks at the others as well, is only
 * needed when the player has moved.
 */
public final class PlayerView {
    /** Models disappear a bit further away than they appear, so they do not flicker at the edge. */
    private static final double REMOVE_DISTANCE_FACTOR = 1.1;

    /**
     * How far away a sub-level is sent for each block of its size. At that distance it is about two pixels wide on a
     * screen of 1080 pixels high. For connected sub-levels, the size of the whole group counts.
     */
    private static final double DISTANCE_PER_BLOCK = 400;

    /** Movement is only sent if it is larger than the distance divided by this, which is about a pixel. */
    private static final double DISTANCE_PER_MOVEMENT = 1000;

    /** Changed models beyond this distance are sent at most once per this many updates, which is 5 minutes. */
    private static final double SLOW_MODEL_DISTANCE = 1000;
    private static final int UPDATES_BETWEEN_SLOW_MODELS = 600;

    /** Sub-levels beyond these distances get half and a quarter of the position updates. */
    private static final double HALF_RATE_DISTANCE = 1000;
    private static final double QUARTER_RATE_DISTANCE = 2000;

    /** How often to look for loaded sub-levels that came into range, went out of range or have a new model. */
    private static final int UPDATES_BETWEEN_CHECKS = 10;

    /**
     * A full scan is done when the player has moved this many blocks. The one after this many updates is for
     * sub-levels that changed just before they were unloaded.
     */
    private static final int UPDATES_BETWEEN_SCANS = 60;
    private static final double MOVEMENT_BETWEEN_SCANS = 100;

    private final Map<KnownSubLevel, Sent> sent = new HashMap<>();
    /** The models that still have to be sent, nearest first. */
    private final Set<KnownSubLevel> missing = new LinkedHashSet<>();
    private int updates;

    @Nullable
    private Vec3 lastScanPosition;
    private int lastScanUpdate;
    private int lastRemovals;

    /**
     * Sends everything that is due.
     *
     * @param maxDistance   how far away the player can see sub-levels
     * @param maxModelBytes how much may be sent on models. The nearest ones go first, and at least one is sent.
     */
    public void update(SubLevelStore store, Vec3 player, double maxDistance, int maxModelBytes,
            Consumer<CustomPacketPayload> out) {
        updates++;
        if (isScanDue(player)) {
            lastScanPosition = player;
            lastScanUpdate = updates;
            lastRemovals = store.removals();
            removeOld(sent.keySet(), store, player, maxDistance, out);
            missing.clear();
            List<KnownSubLevel> near = new ArrayList<>();
            store.grid().forEachNear(player, size -> range(size, maxDistance), near::add);
            findMissing(near, store, player, maxDistance);
            sendPoses(sent.keySet(), player, true, out);
        } else {
            if (lastRemovals != store.removals()) {
                lastRemovals = store.removals();
                removeOld(sent.keySet(), store, player, maxDistance, out);
            }
            boolean isCheckDue = updates % UPDATES_BETWEEN_CHECKS == 0;
            if (isCheckDue) {
                removeOld(store.loaded(), store, player, maxDistance, out);
                findMissing(store.loaded(), store, player, maxDistance);
            }
            sendPoses(store.loaded(), player, isCheckDue, out);
        }
        sendModels(store, maxModelBytes, out);
    }

    private boolean isScanDue(Vec3 player) {
        return lastScanPosition == null
                || updates - lastScanUpdate >= UPDATES_BETWEEN_SCANS
                || !lastScanPosition.closerThan(player, MOVEMENT_BETWEEN_SCANS);
    }

    /** Removes the models of sub-levels that are forgotten or too far away. */
    private void removeOld(Collection<KnownSubLevel> subLevels, SubLevelStore store, Vec3 player, double maxDistance,
            Consumer<CustomPacketPayload> out) {
        List<KnownSubLevel> old = new ArrayList<>();
        for (KnownSubLevel subLevel : subLevels) {
            double maxSentDistance = range(subLevel.groupSize(), maxDistance) * REMOVE_DISTANCE_FACTOR;
            if (sent.containsKey(subLevel)
                    && (distance(subLevel, player) > maxSentDistance || !store.isKnown(subLevel))) {
                old.add(subLevel);
            }
        }
        if (!old.isEmpty()) {
            old.forEach(sent::remove);
            out.accept(new LodRemovePayload(
                    old.stream().map(subLevel -> subLevel.networkPose().networkId()).toList()));
        }
    }

    /** Adds the sub-levels of which a model has to be sent to {@link #missing}. */
    private void findMissing(
            Collection<KnownSubLevel> subLevels, SubLevelStore store, Vec3 player, double maxDistance) {
        boolean isChanged = false;
        for (KnownSubLevel subLevel : subLevels) {
            if (subLevel.model() == null || !store.isKnown(subLevel)) {
                continue;
            }
            Sent last = sent.get(subLevel);
            double distance = distance(subLevel, player);
            if (last == null
                    ? distance <= range(subLevel.groupSize(), maxDistance)
                    : isNewModelDue(subLevel, last, distance)) {
                isChanged |= missing.add(subLevel);
            }
        }
        if (isChanged) {
            List<KnownSubLevel> sorted = new ArrayList<>(missing);
            sorted.sort(Comparator.comparingDouble(subLevel -> distance(subLevel, player)));
            missing.clear();
            missing.addAll(sorted);
        }
    }

    private boolean isNewModelDue(KnownSubLevel subLevel, Sent last, double distance) {
        return last.modelVersion != subLevel.modelVersion()
                && (distance < SLOW_MODEL_DISTANCE || updates - last.modelUpdate >= UPDATES_BETWEEN_SLOW_MODELS);
    }

    private static double range(double groupSize, double maxDistance) {
        return Math.min(maxDistance, groupSize * DISTANCE_PER_BLOCK);
    }

    /** @param all whether to include far away ones that would otherwise have to wait for a later update */
    private void sendPoses(
            Collection<KnownSubLevel> subLevels, Vec3 player, boolean all, Consumer<CustomPacketPayload> out) {
        List<LodPose> poses = new ArrayList<>();
        for (KnownSubLevel subLevel : subLevels) {
            Sent last = sent.get(subLevel);
            if (last == null || last.pose == subLevel.networkPose()) {
                continue;
            }
            double distance = distance(subLevel, player);
            if ((all || isPoseDue(distance)) && isMovementVisible(subLevel, last.pose, distance)) {
                poses.add(subLevel.networkPose());
                last.pose = subLevel.networkPose();
            }
        }
        if (!poses.isEmpty()) {
            out.accept(new LodPosesPayload(poses));
        }
    }

    private void sendModels(SubLevelStore store, int maxBytes, Consumer<CustomPacketPayload> out) {
        int bytes = 0;
        for (Iterator<KnownSubLevel> iterator = missing.iterator(); iterator.hasNext(); ) {
            KnownSubLevel subLevel = iterator.next();
            if (!store.isKnown(subLevel)) {
                iterator.remove();
                continue;
            }
            int size = subLevel.model().length;
            if (bytes > 0 && bytes + size > maxBytes) {
                return;
            }
            bytes += size;
            iterator.remove();
            out.accept(new LodModelPayload(subLevel.id(), subLevel.networkPose(), subLevel.model()));
            sent.put(subLevel, new Sent(subLevel, updates));
        }
    }

    private boolean isPoseDue(double distance) {
        int interval = distance < HALF_RATE_DISTANCE ? 1 : distance < QUARTER_RATE_DISTANCE ? 2 : 4;
        return updates % interval == 0;
    }

    private static boolean isMovementVisible(KnownSubLevel subLevel, LodPose last, double distance) {
        LodPose pose = subLevel.networkPose();
        double visible = distance / DISTANCE_PER_MOVEMENT;
        return pose.center().distanceSquared(last.center()) > visible * visible
                || pose.angleTo(last) * subLevel.modelRadius() > visible;
    }

    private static double distance(KnownSubLevel subLevel, Vec3 player) {
        return subLevel.networkPose().center().distance(player.x, player.y, player.z);
    }

    private static final class Sent {
        private final int modelVersion;
        private final int modelUpdate;
        private LodPose pose;

        private Sent(KnownSubLevel subLevel, int update) {
            modelVersion = subLevel.modelVersion();
            modelUpdate = update;
            pose = subLevel.networkPose();
        }
    }
}
