package com.chimi.menu;

import net.minecraft.client.Minecraft;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * The vertical field of view the game is drawing the world with RIGHT NOW.
 *
 * The block outline, sky and auction hologram are drawn by projecting 3D points onto the screen, so they need the same FOV
 * as the world. The FOV setting alone is wrong whenever something changes the FOV on the fly: Zoomify, spyglass, sprinting,
 * speed effects, bow draw. The game's own "what FOV am I using this frame" method includes all of those (and Zoomify hooks
 * into it), so we ask it. It is found by its shape (returns a number, takes camera + partial tick + boolean) instead of by
 * name, so it keeps working if the name differs. If it can't be found we fall back to the FOV setting and write one line to
 * the game log listing the candidates.
 */
final class ViewFov {
    private ViewFov() {}

    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger("chimismenu");

    private static boolean looked, failed;
    private static Field rendererField;
    private static Method getFov, getCamera;

    // one answer per frame, so the outline + sky + hologram don't each call into the game (and into Zoomify) again
    private static long cachedAt;
    private static double cachedFov;

    /** Vertical FOV in degrees. */
    static double degrees(Minecraft mc, float partialTick) {
        long now = System.nanoTime();
        if (cachedFov > 0 && now - cachedAt < 2_000_000L) return cachedFov; // same frame
        double fov = Double.NaN;
        if (!failed) {
            try {
                Object renderer = renderer(mc);
                if (renderer != null) fov = fromRenderer(renderer, partialTick);
            } catch (Throwable t) {
                failed = true;
                Throwable c = t.getCause() != null ? t.getCause() : t;
                LOG.warn("[Chimi Menu] Could not read the live FOV ({}); using the FOV setting. Zoom will not line up.", c.toString());
            }
        }
        if (Double.isNaN(fov)) fov = mc.options.fov().get();
        cachedFov = Math.max(1.0, Math.min(170.0, fov));
        cachedAt = now;
        return cachedFov;
    }

    private static Object renderer(Minecraft mc) throws Exception {
        if (rendererField == null) {
            for (Field f : Minecraft.class.getDeclaredFields()) {
                if (f.getType().getSimpleName().equals("GameRenderer")) { rendererField = f; f.setAccessible(true); break; }
            }
            if (rendererField == null) throw new NoSuchFieldException("GameRenderer field");
        }
        return rendererField.get(mc);
    }

    /** Pure reflection part (no Minecraft classes), kept separate so it can be tested. NaN if the FOV can't be read. */
    static double fromRenderer(Object renderer, float partialTick) throws Exception {
        if (getFov != null && !getFov.getDeclaringClass().isInstance(renderer)) { looked = false; getFov = null; getCamera = null; }
        if (!looked) {
            looked = true;
            find(renderer.getClass());
        }
        if (getFov == null || getCamera == null) {
            failed = true;
            return Double.NaN;
        }
        Object camera = getCamera.invoke(renderer);
        Object r = getFov.invoke(renderer, camera, partialTick, Boolean.TRUE);
        double d = ((Number) r).doubleValue();
        return d >= 1 && d <= 179 ? d : Double.NaN;
    }

    private static void find(Class<?> type) {
        StringBuilder candidates = new StringBuilder();
        for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
            for (Method m : c.getDeclaredMethods()) {
                Class<?> ret = m.getReturnType();
                Class<?>[] p = m.getParameterTypes();
                if ((ret == double.class || ret == float.class) && p.length >= 1) {
                    candidates.append("\n    ").append(m.getName()).append(java.util.Arrays.toString(p)).append(" -> ").append(ret.getSimpleName());
                }
                if (getFov == null && (ret == double.class || ret == float.class) && p.length == 3
                        && !p[0].isPrimitive() && p[1] == float.class && p[2] == boolean.class) {
                    getFov = m;
                    m.setAccessible(true);
                }
            }
        }
        if (getFov != null) {
            Class<?> camType = getFov.getParameterTypes()[0];
            for (Class<?> c = type; c != null && c != Object.class && getCamera == null; c = c.getSuperclass()) {
                for (Method m : c.getDeclaredMethods()) {
                    if (m.getParameterCount() == 0 && camType.isAssignableFrom(m.getReturnType())) {
                        getCamera = m;
                        m.setAccessible(true);
                        break;
                    }
                }
            }
        }
        if (getFov == null || getCamera == null) {
            LOG.warn("[Chimi Menu] Live FOV lookup failed (fov method: {}, camera getter: {}). Candidates on {}:{}",
                    getFov, getCamera, type.getName(), candidates);
        }
    }
}
