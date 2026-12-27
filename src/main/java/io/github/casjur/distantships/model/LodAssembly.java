package io.github.casjur.distantships.model;

import java.util.List;

/**
 * The model of a whole sub-level.
 *
 * @param body  the blocks of the sub-level itself
 * @param parts the parts that move separately, such as propellers. The middle of block 0, 0, 0 is the point that a part
 *              turns around.
 */
public record LodAssembly(LodModel body, List<LodModel> parts) {
    /** Returns the same model with cells that are twice as wide. */
    public LodAssembly coarser() {
        return new LodAssembly(body.coarser(), parts.stream().map(LodModel::coarser).toList());
    }
}
