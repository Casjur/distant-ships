package io.github.casjur.distantships.server.record;

import io.github.casjur.distantships.model.ModelHash;
import io.github.casjur.distantships.network.LodPartMotion;
import io.github.casjur.distantships.network.LodPose;
import java.util.List;
import java.util.UUID;
import javax.annotation.Nullable;

/**
 * Everything that players can be told about a {@link KnownSubLevel}. It never changes, so any thread can use it.
 *
 * @param model     null if there is no model yet, like the hash. Do not change the array.
 * @param partSizes the width of each part in blocks. Empty if it was not loaded since the server started.
 */
public record SubLevelState(UUID id, UUID group, double groupSize, LodPose pose, @Nullable byte[] model,
        @Nullable ModelHash modelHash, double modelRadius, List<LodPartMotion> partMotions, List<Double> partSizes) {
    public int networkId() {
        return pose.networkId();
    }
}
