package io.github.casjur.distantships.server;

import io.github.casjur.distantships.model.ModelHash;
import io.github.casjur.distantships.network.LodModelPayload;
import io.github.casjur.distantships.network.LodPartMotion;
import io.github.casjur.distantships.network.LodPartsPayload;
import io.github.casjur.distantships.network.LodPose;
import io.github.casjur.distantships.network.LodPosesPayload;
import io.github.casjur.distantships.network.LodRemovePayload;
import io.github.casjur.distantships.network.LodSubLevelPayload;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import javax.annotation.Nullable;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.phys.Vec3;

/**
 * Knows which sub-levels a player was told about, and sends what is missing or has changed.
 *
 * <p>Models are the largest part, and many players still have them on disk. So the client is only told which model a
 * sub-level has, and then asks for the ones that it does not have.
 *
 * <p>Most sub-levels are not loaded, so they do not move or change. To keep updates cheap with many sub-levels and
 * players, an update normally only looks at the ones that are loaded or were recently. A full scan, which looks at the
 * others as well, is only needed when the player has moved, because others may have come into view.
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

    /** About how many bytes it takes to tell a client about a sub-level. */
    private static final int BYTES_PER_SUB_LEVEL = 80;

    /** Changed models beyond this distance are sent at most once per this many updates, which is 5 minutes. */
    private static final double SLOW_MODEL_DISTANCE = 1000;
    private static final int UPDATES_BETWEEN_SLOW_MODELS = 600;

    /**
     * How far away changes in the movement of a part are sent for each block of its size. At that distance it is about
     * four pixels wide on a screen of 1080 pixels high, and clients stop drawing it.
     */
    private static final double DISTANCE_PER_PART_BLOCK = 200;

    /** Sub-levels beyond these distances get half and a quarter of the position updates. */
    private static final double HALF_RATE_DISTANCE = 1000;
    private static final double QUARTER_RATE_DISTANCE = 2000;

    /** How often to look for active sub-levels that came into range, went out of range or have a new model. */
    private static final int UPDATES_BETWEEN_CHECKS = 10;

    /** A full scan is done each time the player has moved this many blocks. */
    private static final double MOVEMENT_BETWEEN_SCANS = 100;

    private final Map<KnownSubLevel, Sent> sent = new HashMap<>();
    /** The same as {@link #sent}, by network id. */
    private final Int2ObjectMap<Sent> sentById = new Int2ObjectOpenHashMap<>();
    /** The part of {@link #sent} that can move. Looked up once in a while, because that takes most of the time. */
    private final List<Sent> movable = new ArrayList<>();
    /** The sub-levels that the player still has to be told about, nearest first. */
    private final Set<KnownSubLevel> missing = new LinkedHashSet<>();
    /** The models that the player asked for. */
    private final List<Sent> requested = new ArrayList<>();
    private boolean isRequestedSorted = true;
    private int updates;

    @Nullable
    private Vec3 lastScanPosition;
    private int lastRemovals;

    /**
     * Sends everything that is due.
     *
     * @param maxDistance   how far away the player can see sub-levels
     * @param maxModelBytes how much may be sent on new sub-levels and models. The nearest ones go first, and at least
     *                      one is sent.
     */
    public void update(SubLevelStore store, Vec3 player, double maxDistance, int maxModelBytes,
            Consumer<CustomPacketPayload> out) {
        updates++;
        if (isScanDue(player)) {
            lastScanPosition = player;
            lastRemovals = store.removals();
            removeOld(sent.keySet(), store, player, maxDistance, out);
            missing.clear();
            List<KnownSubLevel> near = new ArrayList<>();
            store.grid().forEachNear(player, size -> range(size, maxDistance), near::add);
            findMissing(near, store, player, maxDistance);
            findMovable(store);
            sendPoses(sent.values(), player, true, out);
        } else {
            if (lastRemovals != store.removals()) {
                lastRemovals = store.removals();
                removeOld(sent.keySet(), store, player, maxDistance, out);
                findMovable(store);
            }
            boolean isCheckDue = updates % UPDATES_BETWEEN_CHECKS == 0;
            if (isCheckDue) {
                removeOld(store.active(), store, player, maxDistance, out);
                findMissing(store.active(), store, player, maxDistance);
                findMovable(store);
            }
            sendPoses(movable, player, isCheckDue, out);
        }
        // Half is for models, so they do not have to wait until the player knows about everything far away.
        int bytes = sendMissing(store, maxModelBytes / 2, out);
        sendModels(player, maxModelBytes - bytes, out);
    }

    /**
     * Sends models in the next updates. Each one is only sent once, unless the player is told about it again.
     *
     * @param networkIds chosen by the client, so they can be anything
     */
    public void request(List<Integer> networkIds) {
        for (int networkId : networkIds) {
            Sent last = sentById.get(networkId);
            if (last != null && !last.isRequested) {
                last.isRequested = true;
                requested.add(last);
                isRequestedSorted = false;
            }
        }
    }

    private boolean isScanDue(Vec3 player) {
        return lastScanPosition == null || !lastScanPosition.closerThan(player, MOVEMENT_BETWEEN_SCANS);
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
            for (KnownSubLevel subLevel : old) {
                sent.remove(subLevel);
                sentById.remove(subLevel.networkPose().networkId());
            }
            out.accept(new LodRemovePayload(
                    old.stream().map(subLevel -> subLevel.networkPose().networkId()).toList()));
        }
    }

    /** Adds the sub-levels that the player has to be told about to {@link #missing}. */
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
                    : isChangeDue(subLevel, last, distance)) {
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

    private void findMovable(SubLevelStore store) {
        movable.clear();
        for (KnownSubLevel subLevel : store.active()) {
            Sent last = sent.get(subLevel);
            if (last != null) {
                movable.add(last);
            }
        }
    }

    private boolean isChangeDue(KnownSubLevel subLevel, Sent last, double distance) {
        return (!last.modelHash.equals(subLevel.modelHash()) || !last.group.equals(subLevel.group()))
                && (last.isModelGone || distance < SLOW_MODEL_DISTANCE || updates - last.update >= UPDATES_BETWEEN_SLOW_MODELS);
    }

    private static double range(double groupSize, double maxDistance) {
        return Math.min(maxDistance, groupSize * DISTANCE_PER_BLOCK);
    }

    /** @param all whether to include far away ones that would otherwise have to wait for a later update */
    private void sendPoses(
            Collection<Sent> candidates, Vec3 player, boolean all, Consumer<CustomPacketPayload> out) {
        List<LodPose> poses = new ArrayList<>();
        for (Sent last : candidates) {
            KnownSubLevel subLevel = last.subLevel;
            if (last.pose == subLevel.networkPose() && last.partMotions == subLevel.partMotions()) {
                continue;
            }
            double distance = distance(subLevel, player);
            if (last.partMotions != subLevel.partMotions() && last.modelHash.equals(subLevel.modelHash())
                    && (all || isPoseDue(distance))
                    && MovingParts.isDifferent(last.partMotions, subLevel.partMotions(), subLevel.partSizes(),
                            distance / DISTANCE_PER_PART_BLOCK)) {
                out.accept(new LodPartsPayload(subLevel.networkPose().networkId(), subLevel.partMotions()));
                last.partMotions = subLevel.partMotions();
            }
            if ((all || isPoseDue(distance)) && isMovementVisible(subLevel, last.pose, distance)) {
                poses.add(subLevel.networkPose());
                last.pose = subLevel.networkPose();
            }
        }
        if (!poses.isEmpty()) {
            out.accept(new LodPosesPayload(poses));
        }
    }

    /** Returns about how many bytes were sent. */
    private int sendMissing(SubLevelStore store, int maxBytes, Consumer<CustomPacketPayload> out) {
        int bytes = 0;
        for (Iterator<KnownSubLevel> iterator = missing.iterator(); iterator.hasNext() && bytes < maxBytes; ) {
            KnownSubLevel subLevel = iterator.next();
            iterator.remove();
            if (!store.isKnown(subLevel)) {
                continue;
            }
            bytes += BYTES_PER_SUB_LEVEL;
            out.accept(new LodSubLevelPayload(subLevel.id(), subLevel.group(), subLevel.networkPose(),
                    subLevel.modelHash(), subLevel.partMotions()));
            Sent now = new Sent(subLevel, updates);
            sent.put(subLevel, now);
            sentById.put(subLevel.networkPose().networkId(), now);
            movable.add(now);
        }
        return bytes;
    }

    private void sendModels(Vec3 player, int maxBytes, Consumer<CustomPacketPayload> out) {
        if (!isRequestedSorted) {
            requested.sort(Comparator.comparingDouble(last -> distance(last.subLevel, player)));
            isRequestedSorted = true;
        }
        int bytes = 0;
        int done = 0;
        for (Sent last : requested) {
            KnownSubLevel subLevel = last.subLevel;
            // Otherwise it was removed, or the player was told about a newer model and will ask for that.
            if (sent.get(subLevel) == last) {
                if (last.modelHash.equals(subLevel.modelHash())) {
                    int size = subLevel.model().length;
                    if (bytes > 0 && bytes + size > maxBytes) {
                        break;
                    }
                    bytes += size;
                    out.accept(new LodModelPayload(subLevel.networkPose().networkId(), subLevel.model()));
                } else {
                    // It changed in the meantime.
                    last.isModelGone = true;
                    missing.add(subLevel);
                }
            }
            done++;
        }
        requested.subList(0, done).clear();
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
        private final KnownSubLevel subLevel;
        private final ModelHash modelHash;
        private final int update;
        private final UUID group;
        private LodPose pose;
        private List<LodPartMotion> partMotions;
        private boolean isRequested;
        /** Whether the player asked for the model when there already was a newer one, so they have none at all. */
        private boolean isModelGone;

        private Sent(KnownSubLevel subLevel, int update) {
            this.subLevel = subLevel;
            modelHash = subLevel.modelHash();
            this.update = update;
            group = subLevel.group();
            pose = subLevel.networkPose();
            partMotions = subLevel.partMotions();
        }
    }
}
