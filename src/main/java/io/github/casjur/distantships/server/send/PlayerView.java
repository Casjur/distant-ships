package io.github.casjur.distantships.server.send;

import io.github.casjur.distantships.model.ModelHash;
import io.github.casjur.distantships.network.LodModelPayload;
import io.github.casjur.distantships.network.LodPartMotion;
import io.github.casjur.distantships.network.LodPartsPayload;
import io.github.casjur.distantships.network.LodPose;
import io.github.casjur.distantships.network.LodPosesPayload;
import io.github.casjur.distantships.network.LodRemovePayload;
import io.github.casjur.distantships.network.LodSubLevelPayload;
import io.github.casjur.distantships.server.record.MovingParts;
import io.github.casjur.distantships.server.record.SubLevelState;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntIterator;
import it.unimi.dsi.fastutil.ints.IntLinkedOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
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

    /** Changed models beyond this distance are sent at most once in this time. */
    private static final double SLOW_MODEL_DISTANCE = 1000;
    private static final int TICKS_BETWEEN_SLOW_MODELS = 5 * 60 * 20;

    /**
     * How far away changes in the movement of a part are sent for each block of its size. At that distance it is about
     * four pixels wide on a screen of 1080 pixels high, and clients stop drawing it.
     */
    private static final double DISTANCE_PER_PART_BLOCK = 200;

    /** Sub-levels beyond these distances get half and a quarter of the position updates. */
    private static final double HALF_RATE_DISTANCE = 1000;
    private static final double QUARTER_RATE_DISTANCE = 2000;
    /** Clients see a longer time without updates as standing still. */
    private static final int MAX_TICKS_BETWEEN_POSES = 40;

    /** How often to look for active sub-levels that came into range, went out of range or have an old model. */
    private static final int TICKS_BETWEEN_CHECKS = 5 * 20;

    /** Clients do not ask for more than this between two updates. Without a limit, they could fill up the memory. */
    private static final int MAX_NEW_REQUESTS = 100_000;

    /** A full scan is done each time the player has moved this many blocks. */
    private static final double MOVEMENT_BETWEEN_SCANS = 100;

    private final int updatesBetweenSlowModels;
    private final int updatesBetweenChecks;
    private final int maxUpdatesBetweenPoses;

    /** What the player was told, by network id. */
    private final Int2ObjectMap<Sent> sent = new Int2ObjectOpenHashMap<>();
    /** The part of {@link #sent} that can move. Looked up once in a while, because that takes most of the time. */
    private final List<Sent> movable = new ArrayList<>();
    /** The sub-levels that the player still has to be told about, nearest first. */
    private final IntSet missing = new IntLinkedOpenHashSet();
    /** The network ids that the player asked for since the last update. Any thread can add to it. */
    private final Set<Integer> newRequests = ConcurrentHashMap.newKeySet();
    /** The models that the player asked for and did not get yet. */
    private final List<Sent> requested = new ArrayList<>();
    private boolean isRequestedSorted = true;
    private int updates;

    @Nullable
    private Vec3 lastScanPosition;
    private int lastRemovals;
    private double lastMaxDistance;

    /** @param ticksBetweenUpdates how often {@link #update} is called */
    public PlayerView(int ticksBetweenUpdates) {
        updatesBetweenSlowModels = TICKS_BETWEEN_SLOW_MODELS / ticksBetweenUpdates;
        updatesBetweenChecks = TICKS_BETWEEN_CHECKS / ticksBetweenUpdates;
        maxUpdatesBetweenPoses = MAX_TICKS_BETWEEN_POSES / ticksBetweenUpdates;
    }

    /**
     * Sends everything that is due.
     *
     * @param maxDistance   how far away the player can see sub-levels
     * @param maxModelBytes how much may be sent on new sub-levels and models. The nearest ones go first, and at least
     *                      one is sent.
     */
    public void update(SubLevelIndex index, Vec3 player, double maxDistance, int maxModelBytes,
            Consumer<CustomPacketPayload> out) {
        updates++;
        takeRequests();
        // Someone can change the settings while people are playing.
        if (isScanDue(player) || lastMaxDistance != maxDistance) {
            lastMaxDistance = maxDistance;
            lastScanPosition = player;
            lastRemovals = index.removals();
            removeOld(new IntArrayList(sent.keySet()), index, player, maxDistance, out);
            missing.clear();
            findMissing(index.findNear(player, size -> range(size, maxDistance)), index, player, maxDistance);
            findMovable(index);
            sendPoses(sent.values(), index, player, true, out);
        } else {
            if (lastRemovals != index.removals()) {
                lastRemovals = index.removals();
                removeOld(new IntArrayList(sent.keySet()), index, player, maxDistance, out);
                findMovable(index);
            }
            boolean isCheckDue = updates % updatesBetweenChecks == 0;
            if (isCheckDue) {
                List<SubLevelState> active = index.active();
                removeOld(active.stream().map(SubLevelState::networkId).toList(), index, player, maxDistance, out);
                findMissing(active, index, player, maxDistance);
                findMovable(index);
            } else {
                // Without waiting for the next check, so parts that broke off do not appear before the rest changes.
                findMissing(index.newModels(), index, player, maxDistance);
            }
            sendPoses(movable, index, player, isCheckDue, out);
        }
        // Half is for models, so they do not have to wait until the player knows about everything far away.
        int bytes = sendMissing(index, maxModelBytes / 2, out);
        sendModels(index, player, maxModelBytes - bytes, out);
    }

    /**
     * Sends models in the next updates. Each one is only sent once, unless the player is told about it again. Can be
     * called from any thread.
     *
     * @param networkIds chosen by the client, so they can be anything
     */
    public void request(List<Integer> networkIds) {
        if (newRequests.size() < MAX_NEW_REQUESTS) {
            newRequests.addAll(networkIds);
        }
    }

    private void takeRequests() {
        for (Iterator<Integer> iterator = newRequests.iterator(); iterator.hasNext(); ) {
            Sent last = sent.get(iterator.next().intValue());
            iterator.remove();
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
    private void removeOld(List<Integer> networkIds, SubLevelIndex index, Vec3 player, double maxDistance,
            Consumer<CustomPacketPayload> out) {
        List<Integer> old = new ArrayList<>();
        for (int networkId : networkIds) {
            SubLevelState subLevel = index.find(networkId);
            if (sent.containsKey(networkId) && (subLevel == null || distance(subLevel, player)
                    > range(subLevel.groupSize(), maxDistance) * REMOVE_DISTANCE_FACTOR)) {
                old.add(networkId);
            }
        }
        if (!old.isEmpty()) {
            old.forEach(networkId -> sent.remove(networkId.intValue()));
            out.accept(new LodRemovePayload(old));
        }
    }

    /** Adds the sub-levels that the player has to be told about to {@link #missing}. */
    private void findMissing(
            List<SubLevelState> subLevels, SubLevelIndex index, Vec3 player, double maxDistance) {
        boolean isChanged = false;
        for (SubLevelState subLevel : subLevels) {
            if (subLevel.model() == null) {
                continue;
            }
            Sent last = sent.get(subLevel.networkId());
            double distance = distance(subLevel, player);
            if (last == null
                    ? distance <= range(subLevel.groupSize(), maxDistance)
                    : isChangeDue(subLevel, last, distance)) {
                isChanged |= missing.add(subLevel.networkId());
            }
        }
        if (isChanged) {
            List<SubLevelState> sorted = new ArrayList<>(missing.size());
            missing.forEach(networkId -> {
                SubLevelState subLevel = index.find(networkId);
                if (subLevel != null) {
                    sorted.add(subLevel);
                }
            });
            sorted.sort(Comparator.comparingDouble(subLevel -> distance(subLevel, player)));
            missing.clear();
            sorted.forEach(subLevel -> missing.add(subLevel.networkId()));
        }
    }

    private void findMovable(SubLevelIndex index) {
        movable.clear();
        for (SubLevelState subLevel : index.active()) {
            Sent last = sent.get(subLevel.networkId());
            if (last != null) {
                movable.add(last);
            }
        }
    }

    private boolean isChangeDue(SubLevelState subLevel, Sent last, double distance) {
        return (!last.modelHash.equals(subLevel.modelHash()) || !last.group.equals(subLevel.group()))
                && (last.isModelGone || distance < SLOW_MODEL_DISTANCE
                        || updates - last.update >= updatesBetweenSlowModels);
    }

    private static double range(double groupSize, double maxDistance) {
        return Math.min(maxDistance, groupSize * DISTANCE_PER_BLOCK);
    }

    /** @param all whether to include far away ones that would otherwise have to wait for a later update */
    private void sendPoses(Collection<Sent> candidates, SubLevelIndex index, Vec3 player, boolean all,
            Consumer<CustomPacketPayload> out) {
        List<LodPose> poses = new ArrayList<>();
        for (Sent last : candidates) {
            SubLevelState subLevel = index.find(last.networkId);
            if (subLevel == null || last.pose == subLevel.pose() && last.partMotions == subLevel.partMotions()) {
                continue;
            }
            double distance = distance(subLevel, player);
            if (last.partMotions != subLevel.partMotions() && last.modelHash.equals(subLevel.modelHash())
                    && (all || isPoseDue(distance))
                    && MovingParts.isDifferent(last.partMotions, subLevel.partMotions(), subLevel.partSizes(),
                            distance / DISTANCE_PER_PART_BLOCK)) {
                out.accept(new LodPartsPayload(last.networkId, subLevel.partMotions()));
                last.partMotions = subLevel.partMotions();
            }
            if ((all || isPoseDue(distance)) && isMovementVisible(subLevel, last.pose, distance)) {
                poses.add(subLevel.pose());
                last.pose = subLevel.pose();
            }
        }
        if (!poses.isEmpty()) {
            out.accept(new LodPosesPayload(poses));
        }
    }

    /** Returns about how many bytes were sent. */
    private int sendMissing(SubLevelIndex index, int maxBytes, Consumer<CustomPacketPayload> out) {
        int bytes = 0;
        for (IntIterator iterator = missing.iterator(); iterator.hasNext() && bytes < maxBytes; ) {
            SubLevelState subLevel = index.find(iterator.nextInt());
            iterator.remove();
            if (subLevel == null) {
                continue;
            }
            bytes += BYTES_PER_SUB_LEVEL;
            out.accept(new LodSubLevelPayload(subLevel.id(), subLevel.group(), subLevel.pose(),
                    subLevel.modelHash(), subLevel.partMotions()));
            Sent now = new Sent(subLevel, updates);
            sent.put(now.networkId, now);
            movable.add(now);
        }
        return bytes;
    }

    private void sendModels(SubLevelIndex index, Vec3 player, int maxBytes, Consumer<CustomPacketPayload> out) {
        if (!isRequestedSorted) {
            requested.sort(Comparator.comparingDouble(last -> distance(last.pose, player)));
            isRequestedSorted = true;
        }
        int bytes = 0;
        int done = 0;
        for (Sent last : requested) {
            SubLevelState subLevel = index.find(last.networkId);
            // Otherwise it was removed, or the player was told about a newer model and will ask for that.
            if (subLevel != null && sent.get(last.networkId) == last) {
                if (last.modelHash.equals(subLevel.modelHash())) {
                    int size = subLevel.model().length;
                    if (bytes > 0 && bytes + size > maxBytes) {
                        break;
                    }
                    bytes += size;
                    out.accept(new LodModelPayload(last.networkId, subLevel.model()));
                } else {
                    // It changed in the meantime.
                    last.isModelGone = true;
                    missing.add(last.networkId);
                }
            }
            done++;
        }
        requested.subList(0, done).clear();
    }

    private boolean isPoseDue(double distance) {
        int interval = distance < HALF_RATE_DISTANCE ? 1 : distance < QUARTER_RATE_DISTANCE ? 2 : 4;
        return updates % Math.min(interval, maxUpdatesBetweenPoses) == 0;
    }

    private static boolean isMovementVisible(SubLevelState subLevel, LodPose last, double distance) {
        LodPose pose = subLevel.pose();
        double visible = distance / DISTANCE_PER_MOVEMENT;
        return pose.center().distanceSquared(last.center()) > visible * visible
                || pose.angleTo(last) * subLevel.modelRadius() > visible;
    }

    private static double distance(SubLevelState subLevel, Vec3 player) {
        return distance(subLevel.pose(), player);
    }

    private static double distance(LodPose pose, Vec3 player) {
        return pose.center().distance(player.x, player.y, player.z);
    }

    /** What the player was last told about a sub-level. */
    private static final class Sent {
        private final int networkId;
        private final ModelHash modelHash;
        private final int update;
        private final UUID group;
        private LodPose pose;
        private List<LodPartMotion> partMotions;
        private boolean isRequested;
        /** Whether the player asked for the model when there already was a newer one, so they have none at all. */
        private boolean isModelGone;

        private Sent(SubLevelState subLevel, int update) {
            networkId = subLevel.networkId();
            modelHash = subLevel.modelHash();
            this.update = update;
            group = subLevel.group();
            pose = subLevel.pose();
            partMotions = subLevel.partMotions();
        }
    }
}
