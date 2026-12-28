package io.github.casjur.distantships.client.render;

import io.github.casjur.distantships.DistantShips;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import javax.annotation.Nullable;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;

/**
 * Reads the depth of Voxy. It has no API for this, so this uses reflection. If a version of Voxy does not have these
 * fields, its terrain does not hide models, and everything else still works.
 */
final class VoxyTerrain {
    private static final String PACKAGE = "me.cortex.voxy.client.core.";
    private static boolean isUnsupported;

    private VoxyTerrain() {}

    /** @return null if Voxy is not drawing anything */
    @Nullable
    static LodTerrain current() {
        if (isUnsupported) {
            return null;
        }
        try {
            Object renderSystem = Class.forName(PACKAGE + "IGetVoxyRenderSystem").getMethod("getNullable").invoke(null);
            Object viewport = renderSystem == null ? null : call(renderSystem, "getViewport");
            Object pipeline = renderSystem == null ? null : field(renderSystem, "pipeline");
            if (viewport == null || pipeline == null) {
                return null;
            }
            Object texture = call(field(pipeline, "fb"), "getDepthTex");
            if (texture == null) {
                return null;
            }
            // Only newer versions can choose how they store the depth.
            Object properties = hasField(pipeline, "properties") ? field(pipeline, "properties") : null;
            return new LodTerrain(
                    (int) field(texture, "id"), new Matrix4f((Matrix4fc) field(viewport, "projection")),
                    properties != null && (boolean) call(properties, "isReverseZ"),
                    properties != null && (boolean) call(properties, "isZero2One"));
        } catch (ReflectiveOperationException | RuntimeException e) {
            isUnsupported = true;
            DistantShips.LOGGER.warn("Models are not hidden by the terrain of this version of Voxy", e);
            return null;
        }
    }

    private static Object call(Object object, String method) throws ReflectiveOperationException {
        Method found = object.getClass().getMethod(method);
        found.setAccessible(true);
        return found.invoke(object);
    }

    private static Object field(Object object, String name) throws ReflectiveOperationException {
        Field found = find(object.getClass(), name);
        if (found == null) {
            throw new NoSuchFieldException(object.getClass() + " " + name);
        }
        found.setAccessible(true);
        return found.get(object);
    }

    private static boolean hasField(Object object, String name) {
        return find(object.getClass(), name) != null;
    }

    @Nullable
    private static Field find(Class<?> type, String name) {
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            for (Field field : current.getDeclaredFields()) {
                if (field.getName().equals(name)) {
                    return field;
                }
            }
        }
        return null;
    }
}
