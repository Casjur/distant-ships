package io.github.casjur.distantships.server.record;

import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import io.github.casjur.distantships.DistantShips;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import org.joml.Vector3dc;

/**
 * Forgets sub-levels that do not exist any more. Normally Sable tells when one is deleted, but not when someone deletes
 * or replaces its files, or while this mod is not installed.
 *
 * <p>A sub-level is gone if the chunks around it are loaded, and Sable neither has it nor waits to load it. One is
 * checked per tick, and it has to be missing in two rounds.
 */
final class MissingSubLevels {
    static final int TICKS_BETWEEN_ROUNDS = 60 * 20;
    /** Sable can keep a sub-level in the chunk of another one that touches it. */
    private static final int MARGIN_BLOCKS = 64;

    private final SubLevelStore store;
    private final ServerSubLevelContainer container;
    private final Queue<KnownSubLevel> toCheck = new ArrayDeque<>();
    private final Set<UUID> missing = new HashSet<>();
    private int nextRound;

    MissingSubLevels(SubLevelStore store, ServerSubLevelContainer container, int now) {
        this.store = store;
        this.container = container;
        nextRound = now + TICKS_BETWEEN_ROUNDS;
    }

    /** Has to be called every tick. */
    void checkNext(int now) {
        if (toCheck.isEmpty() && now >= nextRound) {
            toCheck.addAll(store.subLevels());
            nextRound = now + TICKS_BETWEEN_ROUNDS;
        }
        KnownSubLevel next = toCheck.poll();
        if (next == null || !store.isKnown(next)) {
            return;
        }
        if (!isMissing(next)) {
            missing.remove(next.id());
        } else if (!missing.add(next.id())) {
            missing.remove(next.id());
            DistantShips.LOGGER.info("Forgetting sub-level {}, because it does not exist any more", next.id());
            store.forget(next.id());
        }
    }

    private boolean isMissing(KnownSubLevel subLevel) {
        return subLevel.hasGroupSize()
                && container.getSubLevel(subLevel.id()) == null
                && container.getHoldingChunkMap().getHoldingSubLevel(subLevel.id()) == null
                && areChunksLoaded(subLevel.pose().position(), subLevel.groupSize() + MARGIN_BLOCKS);
    }

    private boolean areChunksLoaded(Vector3dc center, double distance) {
        ServerLevel level = container.getLevel();
        // For most sub-levels, this is the only chunk that is looked at.
        if (!level.hasChunk(chunk(center.x()), chunk(center.z()))) {
            return false;
        }
        for (int x = chunk(center.x() - distance); x <= chunk(center.x() + distance); x++) {
            for (int z = chunk(center.z() - distance); z <= chunk(center.z() + distance); z++) {
                if (!level.hasChunk(x, z)) {
                    return false;
                }
            }
        }
        return true;
    }

    private static int chunk(double position) {
        return SectionPos.blockToSectionCoord(Mth.floor(position));
    }
}
