package io.github.casjur.distantships.client.render;

import com.seibel.distanthorizons.api.DhApi;
import com.seibel.distanthorizons.api.enums.config.EDhApiDepthDirection;
import com.seibel.distanthorizons.api.enums.config.EDhApiDepthRange;
import com.seibel.distanthorizons.api.interfaces.render.IDhApiRenderProxy;
import com.seibel.distanthorizons.api.methods.events.DhApiEventRegister;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiBeforeRenderPassEvent;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiEventParam;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiRenderParam;
import com.seibel.distanthorizons.api.objects.DhApiResult;
import com.seibel.distanthorizons.api.objects.math.DhApiMat4f;
import io.github.casjur.distantships.DistantShips;
import javax.annotation.Nullable;
import net.irisshaders.iris.compat.dh.DHCompat;
import org.joml.Matrix4f;

/**
 * Reads the depth of Distant Horizons with its API. Only use this class if that mod is there.
 *
 * <p>If a version of it or of Iris does not have what this needs, its terrain does not hide models.
 */
final class DistantHorizonsTerrain {
    private static boolean isUnsupported;
    /** Null if nothing was drawn since the last time. */
    @Nullable
    private static Matrix4f projection;

    static {
        DhApiEventRegister.on(DhApiBeforeRenderPassEvent.class, new RenderListener());
    }

    private DistantHorizonsTerrain() {}

    @Nullable
    static LodTerrain current() {
        Matrix4f drawnWith = projection;
        projection = null;
        if (isUnsupported || drawnWith == null) {
            return null;
        }
        try {
            IDhApiRenderProxy renderer = DhApi.Delayed.renderProxy;
            DhApiResult<Integer> texture = renderer.getDhDepthTextureId();
            if (!texture.success) {
                return null;
            }
            // Iris draws this terrain itself, with another near plane than the one in the API.
            Matrix4f actual = ShaderPacks.areUsed() ? DHCompat.getProjection() : drawnWith;
            return new LodTerrain(texture.payload, actual,
                    renderer.getDepthDirection() == EDhApiDepthDirection.REVERSE_Z,
                    renderer.getDepthRange() == EDhApiDepthRange.ZERO_TO_POS_ONE);
        } catch (LinkageError | RuntimeException e) {
            isUnsupported = true;
            DistantShips.LOGGER.warn("Models are not hidden by the terrain of this version of Distant Horizons", e);
            return null;
        }
    }

    private static final class RenderListener extends DhApiBeforeRenderPassEvent {
        @Override
        public void beforeRender(DhApiEventParam<DhApiRenderParam> event) {
            DhApiMat4f matrix = event.value.dhProjectionMatrix;
            // Their names start with the row, and those of JOML with the column.
            projection = new Matrix4f(
                    matrix.m00, matrix.m10, matrix.m20, matrix.m30,
                    matrix.m01, matrix.m11, matrix.m21, matrix.m31,
                    matrix.m02, matrix.m12, matrix.m22, matrix.m32,
                    matrix.m03, matrix.m13, matrix.m23, matrix.m33);
        }
    }
}
