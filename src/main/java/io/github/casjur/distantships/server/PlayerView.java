package io.github.casjur.distantships.server;

import io.github.casjur.distantships.network.LodModelPayload;
import io.github.casjur.distantships.network.LodPose;
import io.github.casjur.distantships.network.LodPosesPayload;
import io.github.casjur.distantships.network.LodRemovePayload;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import javax.annotation.Nullable;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.phys.Vec3;

/**
 * Knows which models a player has, and sends what is missing or has changed.
 *
 * <p>Most sub-levels are not loaded, so they do not move. To keep updates cheap with many sub-levels and players, an
 * update normally only looks at the loaded ones. Once in a while, a full scan looks at all of them.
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

    /** A full scan is done after this many updates, or sooner if the player has moved this many blocks. */
    private static final int UPDATES_BETWEEN_SCANS = 10;
    private static final double MOVEMENT_BETWEEN_SCANS = 100;

    private final Map<UUID, Sent> sent = new HashMap<>();
    /** The models that still have to be sent, nearest first. */
    private final Deque<KnownSubLevel> missing = new ArrayDeque<>();
    private int updates;

    @Nullable
    private Vec3 lastScanPosition;
    private int lastScanUpdate;
    private int lastScanRemovals;

    /**
     * Sends everything that is due.
     *
     * @param maxDistance   how far away the player can see sub-levels
     * @param maxModelBytes how much may be sent on models. The nearest ones go first, and at least one is sent.
     */
    public void update(SubLevelStore store, Vec3 player, double maxDistance, int maxModelBytes,
            Consumer<CustomPacketPayload> out) {
        updates++;
        if (isScanDue(store, player)) {
            lastScanPosition = player;
            lastScanUpdate = updates;
            lastScanRemovals = store.removals();
            removeOld(store, player, maxDistance, out);
            findMissing(store, player, maxDistance);
            sendPoses(store.all(), player, true, out);
        } else {
            sendPoses(store.loaded(), player, false, out);
        }
        sendModels(maxModelBytes, out);
    }

    private boolean isScanDue(SubLevelStore store, Vec3 player) {
        return lastScanPosition == null
                || updates - lastScanUpdate >= UPDATES_BETWEEN_SCANS
                || !lastScanPosition.closerThan(player, MOVEMENT_BETWEEN_SCANS)
                || lastScanRemovals != store.removals();
    }

    private void removeOld(SubLevelStore store, Vec3 player, double maxDistance, Consumer<CustomPacketPayload> out) {
        List<Integer> removed = new ArrayList<>();
        for (Iterator<Map.Entry<UUID, Sent>> iterator = sent.entrySet().iterator(); iterator.hasNext(); ) {
            Map.Entry<UUID, Sent> entry = iterator.next();
            KnownSubLevel subLevel = store.find(entry.getKey());
            if (subLevel == null 
                    || distance(subLevel, player) > range(subLevel, maxDistance) * REMOVE_DISTANCE_FACTOR) {
                removed.add(entry.getValue().networkId);
                iterator.remove();
            }
        }
        if (!removed.isEmpty()) {
            out.accept(new LodRemovePayload(removed));
        }
    }

    private void findMissing(SubLevelStore store, Vec3 player, double maxDistance) {
        List<KnownSubLevel> found = new ArrayList<>();
        for (KnownSubLevel subLevel : store.all()) {
            if (subLevel.model() == null) {
                continue;
            }
            Sent last = sent.get(subLevel.id());
            double distance = distance(subLevel, player);
            if (last == null ? distance <= range(subLevel, maxDistance) : isNewModelDue(subLevel, last, distance)) {
                found.add(subLevel);
            }
        }
        found.sort(Comparator.comparingDouble(subLevel -> distance(subLevel, player)));
        missing.clear();
        missing.addAll(found);
    }

    private boolean isNewModelDue(KnownSubLevel subLevel, Sent last, double distance) {
        return last.modelVersion != subLevel.modelVersion()
                && (distance < SLOW_MODEL_DISTANCE || updates - last.modelUpdate >= UPDATES_BETWEEN_SLOW_MODELS);
    }

    private static double range(KnownSubLevel subLevel, double maxDistance) {
        return Math.min(maxDistance, subLevel.groupSize() * DISTANCE_PER_BLOCK);
    }

    /** @param all whether to include far away ones that would otherwise have to wait for a later update */
    private void sendPoses(
            Collection<KnownSubLevel> subLevels, Vec3 player, boolean all, Consumer<CustomPacketPayload> out) {
        List<LodPose> poses = new ArrayList<>();
        for (KnownSubLevel subLevel : subLevels) {
            Sent last = sent.get(subLevel.id());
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

    private void sendModels(int maxBytes, Consumer<CustomPacketPayload> out) {
        int bytes = 0;
        while (!missing.isEmpty()) {
            KnownSubLevel subLevel = missing.peek();
            int size = subLevel.model().length;
            if (bytes > 0 && bytes + size > maxBytes) {
                return;
            }
            bytes += size;
            missing.remove();
            out.accept(new LodModelPayload(subLevel.id(), subLevel.networkPose(), subLevel.model()));
            sent.put(subLevel.id(), new Sent(subLevel, updates));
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
        private final int networkId;
        private final int modelVersion;
        private final int modelUpdate;
        private LodPose pose;

        private Sent(KnownSubLevel subLevel, int update) {
            networkId = subLevel.networkPose().networkId();
            modelVersion = subLevel.modelVersion();
            modelUpdate = update;
            pose = subLevel.networkPose();
        }
    }
}
