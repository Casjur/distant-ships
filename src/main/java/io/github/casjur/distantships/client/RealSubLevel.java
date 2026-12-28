package io.github.casjur.distantships.client;

import dev.ryanhcode.sable.companion.math.BoundingBox3ic;
import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import dev.ryanhcode.sable.sublevel.render.SubLevelRenderData;
import javax.annotation.Nullable;
import net.minecraft.core.SectionPos;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/** Watches the sub-level that Sable has itself, so it can take over from its model and back without a visible jump. */
final class RealSubLevel {
    /** Sable may not finish what cannot be seen, so do not wait for it longer than this. */
    private static final long MAX_MILLIS_UNTIL_READY = 10_000;
    /** How long it takes to go back to the position from the server after the real sub-level is gone. */
    private static final double LEAD_FADE_MILLIS = 1000;

    /** Null while Sable does not have it. */
    @Nullable
    private ClientSubLevel current;
    private long sinceMillis;
    private boolean isReady;
    /** How far it, or one that it is connected to, was ahead of the model when it was last seen. */
    private final Vector3d lead = new Vector3d();
    private long leadMillis;

    /** Call this when Sable does not have it. */
    void clear() {
        current = null;
    }

    /**
     * Call this in every frame in which Sable has it.
     *
     * @return whether Sable shows it. It needs some time to prepare the blocks after it receives them, and until then
     *         the model has to stay.
     */
    boolean update(ClientSubLevel subLevel, long nowMillis) {
        if (current != subLevel) {
            current = subLevel;
            sinceMillis = nowMillis;
            isReady = false;
        }
        // Once it is visible it stays visible, also while Sable prepares changed blocks.
        boolean wasReady = isReady;
        isReady = isReady || isPrepared(subLevel) || nowMillis - sinceMillis > MAX_MILLIS_UNTIL_READY;
        // One frame later, so there is never a frame without either of them.
        return wasReady;
    }

    private static boolean isPrepared(ClientSubLevel subLevel) {
        BoundingBox3ic bounds = subLevel.getPlot().getBoundingBox();
        SubLevelRenderData renderData = subLevel.getRenderData();
        return renderData != null && SectionPos.betweenClosedStream(
                        SectionPos.blockToSectionCoord(bounds.minX()), SectionPos.blockToSectionCoord(bounds.minY()),
                        SectionPos.blockToSectionCoord(bounds.minZ()), SectionPos.blockToSectionCoord(bounds.maxX()),
                        SectionPos.blockToSectionCoord(bounds.maxY()), SectionPos.blockToSectionCoord(bounds.maxZ()))
                .allMatch(section -> renderData.isSectionCompiled(section.x(), section.y(), section.z()));
    }

    /**
     * Remembers how far it is ahead of its model. Positions from the server are always a bit late, so without this, a
     * moving sub-level would jump back when its model appears. Only call this after {@link #update}.
     *
     * @param plotCenter  the middle of the model, in the coordinates of Sable's plot
     * @param modelCenter the same, where the server says that it is
     */
    void measureLead(Vector3dc plotCenter, Vector3dc modelCenter, long nowMillis) {
        current.renderPose().transformPosition(plotCenter, lead).sub(modelCenter);
        leadMillis = nowMillis;
    }

    /** Uses how far a connected sub-level is ahead. */
    void copyLead(RealSubLevel other) {
        lead.set(other.lead);
        leadMillis = other.leadMillis;
    }

    /** Moves the middle of a model to where the real one is, or was a moment ago. */
    Vector3d addLead(Vector3d modelCenter, long nowMillis) {
        double fade = Math.max(0, 1 - (nowMillis - leadMillis) / LEAD_FADE_MILLIS);
        return modelCenter.fma(fade, lead);
    }
}
