package io.github.casjur.distantships.client;

import io.github.casjur.distantships.model.LodMesher;
import io.github.casjur.distantships.model.LodModel;
import io.github.casjur.distantships.model.LodQuad;
import java.util.ArrayList;
import java.util.List;

/**
 * One level of detail of a model.
 *
 * @param cellSize the width of a cell in blocks
 * @param quads    the outside of the model, measured in cells
 */
record LodLevel(int cellSize, List<LodQuad> quads) {
    /** Models of fewer cells than this in every direction do not get simpler. */
    private static final int MIN_CELLS = 8;

    /** Makes all levels of a model, starting with the most detailed one. Safe to use on any thread. */
    static List<LodLevel> of(LodModel model) {
        List<LodLevel> levels = new ArrayList<>();
        levels.add(new LodLevel(model.cellSize(), LodMesher.mesh(model, BlockFaceColors::get)));
        LodModel coarser = model;
        while (Math.max(coarser.sizeX(), Math.max(coarser.sizeY(), coarser.sizeZ())) > MIN_CELLS) {
            coarser = coarser.coarser();
            levels.add(new LodLevel(coarser.cellSize(), LodMesher.mesh(coarser, BlockFaceColors::get)));
        }
        return levels;
    }
}
