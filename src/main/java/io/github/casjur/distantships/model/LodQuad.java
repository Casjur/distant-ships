package io.github.casjur.distantships.model;

import net.minecraft.core.Direction;

/**
 * A single-coloured rectangle on the outside of a {@link LodModel}, measured in cells.
 *
 * <p>Its width runs along the axis after the axis it faces, and its height along the one after that, in the
 * order X, Y, Z, X.
 *
 * @param x          the lowest corner of the rectangle
 * @param color      the colour as 0xRRGGBB
 * @param blockLight from 0 to 15
 * @param skyLight   from 0 to 15
 */
public record LodQuad(
        Direction face, int x, int y, int z, int width, int height, int color, int blockLight, int skyLight) {}
