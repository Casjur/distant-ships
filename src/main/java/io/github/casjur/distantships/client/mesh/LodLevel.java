package io.github.casjur.distantships.client.mesh;

import io.github.casjur.distantships.model.LodLight;
import io.github.casjur.distantships.model.LodMesher;
import io.github.casjur.distantships.model.LodModel;
import io.github.casjur.distantships.model.LodQuad;
import java.util.ArrayList;
import java.util.List;

/**
 * One level of detail of a model, made of single-coloured cells.
 *
 * @param cellSize the width of a cell in blocks
 * @param quads    the outside of the model, measured in cells
 */
public record LodLevel(int cellSize, List<LodQuad> quads) {
    /** Models of fewer cells than this in every direction do not get simpler. */
    private static final int MIN_CELLS = 8;

    /** Makes all levels of a model, starting with the most detailed one. Safe to use on any thread. */
    public static List<LodLevel> of(LodModel model) {
        List<LodLevel> levels = new ArrayList<>();
        LodModel current = model.withoutSmallBlocks();
        LodLight light = LodLight.of(model);
        levels.add(new LodLevel(current.cellSize(), LodMesher.mesh(current, light, BlockFaceColors::get)));
        while (Math.max(current.sizeX(), Math.max(current.sizeY(), current.sizeZ())) > MIN_CELLS) {
            LodModel coarser = current.coarser();
            light = light.coarser(coarser);
            current = coarser;
            levels.add(new LodLevel(current.cellSize(), LodMesher.mesh(current, light, BlockFaceColors::get)));
        }
        return levels;
    }
}
