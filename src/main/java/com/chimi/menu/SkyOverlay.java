package com.chimi.menu;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.Random;

/**
 * Custom skies. Each sky (sunset streaks, galaxy gas clouds, storm clouds, aurora...) is painted once into a cube map
 * by {@link SkyBake} on a background thread. Every frame the part of that cube map you are looking at is copied into a
 * small texture and stretched over the screen, so the sky is smooth and detailed instead of coloured blocks.
 * Terrain, trees and buildings that block the sky are found with a horizon scan (rays around you, refreshed
 * continuously), so the sky is only drawn where real sky is visible. First person, overworld only.
 */
public final class SkyOverlay {
    private SkyOverlay() {}

    /** If the sky shows up with red and blue swapped (orange sunset looks blue), flip this to true. */
    private static final boolean ABGR = false;

    /** spec = how the sky is painted (null = vanilla). stars/starTint = the twinkling stars drawn on top. moon = disc colour (0 = none). */
    public record Preset(String name, SkyBake.Spec spec, int stars, int starTint, int moon) {
        public int dot() {
            if (spec == null) return 0xFFA0A0A0;
            int style = spec.style();
            return 0xFF000000 | (style == SkyBake.NIGHT || style == SkyBake.NEBULA ? spec.horizon() : spec.mid());
        }
    }

    public static final Preset[] PRESETS = {
            new Preset("Default", null, 0, 0, 0),
            new Preset("Aurora", SkyBake.AURORA, 220, 0xDFFFF4, 0),
            new Preset("Galaxy", SkyBake.GALAXY, 300, 0xFFFFFF, 0),
            new Preset("Golden Sunset", SkyBake.GOLDEN, 0, 0xFFFFFF, 0),
            new Preset("Pink Dusk", SkyBake.PINK, 40, 0xFFFFFF, 0),
            new Preset("Neon", SkyBake.NEON, 200, 0xFFFFFF, 0),
            new Preset("Blood Moon", SkyBake.BLOOD, 140, 0xFFC8C8, 0xD02020),
            new Preset("Midnight", SkyBake.MIDNIGHT, 300, 0xFFFFFF, 0),
            new Preset("Storm Clouds", SkyBake.STORM_CLOUDS, 0, 0xFFFFFF, 0),
    };

    public static Preset current() {
        for (Preset p : PRESETS) if (p.name().equals(Config.I.skyPreset)) return p;
        return PRESETS[0];
    }

    // ---------- fixed star field ----------
    private static final int MAX_STARS = 300;
    private static final double[][] STAR = new double[MAX_STARS][5]; // x, y, z (unit), size, phase
    static {
        Random r = new Random(1337);
        for (int i = 0; i < MAX_STARS; i++) {
            double th = r.nextDouble() * Math.PI * 2, y = 0.03 + r.nextDouble() * 0.97, rr = Math.sqrt(1 - y * y);
            STAR[i][0] = rr * Math.cos(th);
            STAR[i][1] = y;
            STAR[i][2] = rr * Math.sin(th);
            STAR[i][3] = r.nextDouble() < 0.12 ? 2 : 1;
            STAR[i][4] = r.nextDouble() * 6.28;
        }
    }

    // ---------- horizon scan: highest blocked elevation (radians) for each compass direction ----------
    private static final int N = 120;                         // directions around you (3 degrees apart)
    private static final double RANGE = 192;                  // how far the scan looks
    private static final double[] SCAN_DEG = {0, 2, 4, 7, 10, 14, 19, 25, 33, 43, 55, 70};
    private static final double[] horizon = new double[N];
    private static int scanCursor;
    private static int horizonVer;                           // bumped whenever the horizon shape changes
    private static final int SCAN_PER_FRAME = 2;

    private static boolean blocked(Minecraft mc, Vec3 eye, double az, double elevRad) {
        Vec3 to = eye.add(-Math.sin(az) * Math.cos(elevRad) * RANGE, Math.sin(elevRad) * RANGE, Math.cos(az) * Math.cos(elevRad) * RANGE);
        var hit = mc.level.clip(new ClipContext(eye, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, mc.player));
        return hit.getType() != HitResult.Type.MISS;
    }

    private static void scan(Minecraft mc, Vec3 eye) {
        for (int n = 0; n < SCAN_PER_FRAME; n++) {
            int i = scanCursor;
            scanCursor = (scanCursor + 1) % N;
            double az = i * (Math.PI * 2 / N);
            double result = Math.PI / 2;
            for (int k = 0; k < SCAN_DEG.length; k++) {
                if (blocked(mc, eye, az, Math.toRadians(SCAN_DEG[k]))) continue;
                if (k == 0) { result = 0; break; }
                // the edge lies between the last blocked ray and this free one: narrow it down
                double lo = SCAN_DEG[k - 1], hi = SCAN_DEG[k];
                for (int it = 0; it < 2; it++) {
                    double mid = (lo + hi) / 2;
                    if (blocked(mc, eye, az, Math.toRadians(mid))) lo = mid; else hi = mid;
                }
                result = Math.toRadians((lo + hi) / 2);
                break;
            }
            if (Math.abs(horizon[i] - result) > 1e-4) horizonVer++;
            horizon[i] = result;
        }
    }

    private static double horizonAt(double az) {
        double t = az / (Math.PI * 2);
        t -= Math.floor(t);
        double f = t * N;
        int i0 = (int) f % N, i1 = (i0 + 1) % N;
        double u = f - Math.floor(f);
        return horizon[i0] * (1 - u) + horizon[i1] * u;
    }

    // ---------- camera ----------
    private static double fx, fy, fz, rx, rz, ux, uy, uz, focal;
    private static int cxs, cys;

    private static double[] project(double x, double y, double z) {
        double d = x * fx + y * fy + z * fz;
        if (d < 0.08) return null;
        double sx = x * rx + z * rz, sy = x * ux + y * uy + z * uz;
        return new double[]{cxs + sx / d * focal, cys - sy / d * focal, d};
    }

    /** Unit view direction of a screen pixel (real pixels). */
    private static double dnx, dny, dnz;
    private static void dir(double x, double y) {
        double a = (x - cxs) / focal, b = -(y - cys) / focal;
        double vx = fx + a * rx + b * ux, vy = fy + b * uy, vz = fz + a * rz + b * uz;
        double len = Math.sqrt(vx * vx + vy * vy + vz * vz);
        dnx = vx / len; dny = vy / len; dnz = vz / len;
    }

    private static boolean skyAt(double x, double y) {
        dir(x, y);
        if (dny <= 0) return false;
        return Math.asin(dny) >= horizonAt(Math.atan2(-dnx, dnz));
    }

    // ---------- baking (background thread) ----------
    private static volatile SkyBake baked;
    private static volatile String bakedName = "";
    private static volatile boolean baking;

    private static void ensureBaked(Preset p) {
        if (baking || p.name().equals(bakedName)) return;
        baking = true;
        final Preset want = p;
        Thread t = new Thread(() -> {
            SkyBake b = null;
            try {
                b = SkyBake.bake(want.spec());
            } catch (Throwable ignored) {
            } finally {
                baked = b;
                bakedName = want.name();   // also set on failure, so a broken bake is not retried every frame
                baking = false;
            }
        }, "chimi-sky-bake");
        t.setDaemon(true);
        t.start();
    }

    // ---------- the screen texture ----------
    private static final Identifier TEX = Identifier.fromNamespaceAndPath(ChimiMenuClient.ID, "sky_overlay");
    private static DynamicTexture dyn;
    private static NativeImage img;
    private static int tw, th;
    private static boolean texValid;
    private static SkyBake lastBake;
    private static double lastYaw, lastPit, lastFov;
    private static int lastVer = -1;
    private static long lastTick = -1;

    private static void ensureTexture(Minecraft mc, int w, int h) {
        if (dyn != null && w == tw && h == th) return;
        mc.getTextureManager().release(TEX);
        img = new NativeImage(w, h, true);
        dyn = new DynamicTexture(() -> "chimismenu_sky", img);
        mc.getTextureManager().register(TEX, dyn);
        tw = w;
        th = h;
        texValid = false;
    }

    /** Fills the texture: for each column find where terrain starts, then look up the baked sky for every sky pixel above it. */
    private static void renderTexture(SkyBake bake, double sx, double sy) {
        for (int c = 0; c < tw; c++) {
            double X = (c + 0.5) * sx;
            int lo = 0, hi = th;                              // lo ends up = number of sky rows in this column
            while (lo < hi) {
                int mid = (lo + hi) >>> 1;
                if (skyAt(X, (mid + 0.5) * sy)) lo = mid + 1; else hi = mid;
            }
            double a = (X - cxs) / focal;
            double bx = fx + a * rx, by = fy, bz = fz + a * rz;
            for (int r = 0; r < lo; r++) {
                double b = -((r + 0.5) * sy - cys) / focal;
                int rgb = bake.pixel(bx + b * ux, by + b * uy, bz + b * uz);
                img.setPixel(c, r, ABGR ? 0xFF000000 | ((rgb & 255) << 16) | (rgb & 0xFF00) | ((rgb >> 16) & 255) : 0xFF000000 | rgb);
            }
            for (int r = lo; r < th; r++) img.setPixel(c, r, 0);
        }
    }

    public static void draw(GuiGraphicsExtractor g, DeltaTracker delta) {
        Preset p = current();
        Minecraft mc = Minecraft.getInstance();
        if (!Config.I.skyOverlay || p.spec() == null || mc.player == null || mc.level == null) return;
        if (mc.level.dimension() != Level.OVERWORLD) return;
        if (!mc.options.getCameraType().isFirstPerson() || mc.player.isUnderWater()) return;

        ensureBaked(p);
        SkyBake bake = baked;
        if (bake == null || !p.name().equals(bakedName)) return;   // still painting (about a second) or failed: vanilla sky shows

        float pt = delta.getGameTimeDeltaPartialTick(true);
        Vec3 eye = mc.player.getEyePosition(pt);
        scan(mc, eye);

        int rw = mc.getWindow().getWidth(), rh = mc.getWindow().getHeight();
        double yawDeg = mc.player.getViewYRot(pt), pitDeg = mc.player.getViewXRot(pt);
        double yaw = Math.toRadians(yawDeg), pit = Math.toRadians(pitDeg);
        fx = -Math.sin(yaw) * Math.cos(pit);
        fy = -Math.sin(pit);
        fz = Math.cos(yaw) * Math.cos(pit);
        rx = -Math.cos(yaw);
        rz = -Math.sin(yaw);
        ux = -rz * fy;
        uy = rz * fx - rx * fz;
        uz = rx * fy;
        cxs = rw / 2;
        cys = rh / 2;
        double fov = Math.round(ViewFov.degrees(mc, pt) * 4) / 4.0; // real FOV (Zoomify etc.), rounded so the sky isn't re-baked for tiny changes
        focal = (rh / 2.0) / Math.tan(Math.toRadians(fov) / 2);

        double t = System.currentTimeMillis() / 1000.0;

        // texture size from the detail setting: 9000 = about 640x360, 20000 = about 960x540 (never bigger than the screen)
        double texels = Math.max(90000, Math.min(2_100_000, Config.I.skyCells * 25.0));
        double scale = Math.max(1.0, Math.sqrt((double) rw * rh / texels));
        int nw = (int) Math.ceil(rw / scale), nh = (int) Math.ceil(rh / scale);
        ensureTexture(mc, nw, nh);

        long tick = bake.animated() ? (long) (t * 30) : 0;
        boolean dirty = !texValid || bake != lastBake || yawDeg != lastYaw || pitDeg != lastPit || fov != lastFov
                || horizonVer != lastVer || tick != lastTick;
        if (dirty) {
            bake.animate(t);
            renderTexture(bake, rw / (double) tw, rh / (double) th);
            dyn.upload();
            texValid = true;
            lastBake = bake;
            lastYaw = yawDeg; lastPit = pitDeg; lastFov = fov; lastVer = horizonVer; lastTick = tick;
        }

        // draw in real screen pixels instead of GUI pixels
        float inv = (float) (1.0 / Math.max(1.0, mc.getWindow().getGuiScale()));
        g.pose().pushMatrix();
        g.pose().scale(inv, inv);

        g.blit(RenderPipelines.GUI_TEXTURED, TEX, 0, 0, 0f, 0f, rw, rh, tw, th, tw, th);

        // moon (soft glow + disc)
        if (p.moon() != 0) {
            double mx = 0.55, my = 0.62, mz = -0.55, ml = Math.sqrt(mx * mx + my * my + mz * mz);
            mx /= ml; my /= ml; mz /= ml;
            double[] m = project(mx, my, mz);
            if (m != null && Math.asin(my) >= horizonAt(Math.atan2(-mx, mz))) {
                int r = (int) Math.max(10, focal * 0.06 / m[2]);
                disc(g, (int) m[0], (int) m[1], (int) (r * 1.7), (0x22 << 24) | p.moon());
                disc(g, (int) m[0], (int) m[1], (int) (r * 1.3), (0x33 << 24) | p.moon());
                disc(g, (int) m[0], (int) m[1], r, 0xE0000000 | p.moon());
            }
        }

        // twinkling stars
        double tw2 = System.currentTimeMillis() / 700.0;
        int n = Math.min(MAX_STARS, p.stars());
        for (int i = 0; i < n; i++) {
            double sx = STAR[i][0], sy = STAR[i][1], sz = STAR[i][2];
            if (Math.asin(sy) < horizonAt(Math.atan2(-sx, sz))) continue;
            double[] s = project(sx, sy, sz);
            if (s == null) continue;
            int x = (int) s[0], y = (int) s[1];
            if (x < 0 || y < 0 || x >= rw || y >= rh) continue;
            int al = (int) (170 + 85 * Math.sin(tw2 + STAR[i][4]));
            int size = STAR[i][3] == 2 ? 3 : 2;
            g.fill(x, y, x + size, y + size, (Math.max(90, Math.min(255, al)) << 24) | p.starTint());
        }
        g.pose().popMatrix();
    }

    private static void disc(GuiGraphicsExtractor g, int cx, int cy, int r, int argb) {
        for (int dy = -r; dy < r; dy++) {
            int hw = (int) Math.sqrt((double) r * r - (double) dy * dy);
            g.fill(cx - hw, cy + dy, cx + hw, cy + dy + 1, argb);
        }
    }
}
