package com.chimi.menu;

import java.util.Random;
import java.util.stream.IntStream;

/**
 * Bakes a whole sky into a cube map once (in the background), so drawing it every frame is just cheap texture lookups.
 * This is what lets the sky have real clouds, nebulae and sunsets instead of flat coloured blocks.
 * No Minecraft code in here on purpose.
 */
public final class SkyBake {
    public static final int PLAIN = 0, SUNSET = 1, NEBULA = 2, STORM = 3, NIGHT = 4;

    /** All colours are 0xRRGGBB. lit/dark = cloud colours, glow = sun / light colour (nebula: third colour), nA/nB = nebula colours. */
    public record Spec(int style, int top, int mid, int horizon, int glow, int lit, int dark, int nA, int nB,
                       boolean aurora, double stars) {}

    // ---------- the presets' looks ----------
    public static final Spec GOLDEN = new Spec(SUNSET, 0x241A78, 0xC02A4E, 0xFF8A30, 0xFFEBB0, 0xFF6A38, 0x2E1664, 0, 0, false, 0);
    public static final Spec PINK = new Spec(SUNSET, 0x4A5CAC, 0xC87FBC, 0xFFB0C4, 0xFFC4B0, 0xFFB4CC, 0x5C4C9C, 0, 0, false, 0.0002);
    public static final Spec GALAXY = new Spec(NEBULA, 0x04020E, 0x150A36, 0x4C2A86, 0x3A78FF, 0, 0, 0x8A3FF0, 0xFF4FD8, false, 0.0030);
    public static final Spec NEON = new Spec(NEBULA, 0x06001A, 0x240A48, 0x701A86, 0x2BE7FF, 0, 0, 0xFF2BD6, 0x2BE7FF, false, 0.0010);
    public static final Spec AURORA = new Spec(NIGHT, 0x02061C, 0x08204A, 0x0F4A6C, 0, 0, 0, 0, 0, true, 0.0012);
    public static final Spec BLOOD = new Spec(NIGHT, 0x0E0003, 0x3A0710, 0x7A0F14, 0, 0x8A2C2C, 0x240407, 0, 0, false, 0.0006);
    public static final Spec MIDNIGHT = new Spec(NIGHT, 0x010208, 0x040E26, 0x0E2552, 0, 0, 0, 0x2A3F9A, 0x6A4FC0, false, 0.0018);
    public static final Spec STORM_CLOUDS = new Spec(STORM, 0x0A1A3A, 0x2A4A7C, 0x92B4D4, 0xFFF2DE, 0xF4F8FF, 0x2A3E66, 0, 0, false, 0);

    public static final int FACE = 640;           // texels per cube face
    private static final double SX = 0.795, SY = 0.125, SZ = 0.594; // sun direction (unit-ish, set below)
    private static final double SL = Math.sqrt(SX * SX + SY * SY + SZ * SZ);

    private final int[][] faces = new int[6][];
    private int[][] layer;                          // aurora curtains (added on top, slowly rotating)
    private double c1 = 1, s1 = 0, c2 = 1, s2 = 0;

    private SkyBake() {}

    // =====================================================================================================
    //  per-frame sampling
    // =====================================================================================================

    /** Call once per frame before pixel(): moves the aurora curtains. */
    public void animate(double seconds) {
        double a1 = seconds * 0.020, a2 = -seconds * 0.013 + 1.7;
        c1 = Math.cos(a1); s1 = Math.sin(a1); c2 = Math.cos(a2); s2 = Math.sin(a2);
    }

    public boolean animated() { return layer != null; }

    /** Colour (0xRRGGBB) of the sky in direction (x,y,z). The direction does not need to be normalised. */
    public int pixel(double x, double y, double z) {
        int c = sample(faces, x, y, z);
        if (layer == null) return c;
        int a = sample(layer, x * c1 - z * s1, y, x * s1 + z * c1);
        int b = sample(layer, x * c2 - z * s2, y, x * s2 + z * c2);
        int r = Math.min(255, ((c >> 16) & 255) + (int) (((a >> 16) & 255) * 0.85) + (int) (((b >> 16) & 255) * 0.60));
        int g = Math.min(255, ((c >> 8) & 255) + (int) (((a >> 8) & 255) * 0.85) + (int) (((b >> 8) & 255) * 0.60));
        int bl = Math.min(255, (c & 255) + (int) ((a & 255) * 0.85) + (int) ((b & 255) * 0.60));
        return (r << 16) | (g << 8) | bl;
    }

    private static int sample(int[][] f, double x, double y, double z) {
        double ax = Math.abs(x), ay = Math.abs(y), az = Math.abs(z);
        int face;
        double ma, sc, tc;
        if (ax >= ay && ax >= az) {
            ma = ax; tc = -y;
            if (x > 0) { face = 0; sc = -z; } else { face = 1; sc = z; }
        } else if (ay >= az) {
            ma = ay;
            if (y > 0) { face = 2; sc = x; tc = z; } else { face = 3; sc = x; tc = -z; }
        } else {
            ma = az; tc = -y;
            if (z > 0) { face = 4; sc = x; } else { face = 5; sc = -x; }
        }
        double inv = 0.5 / ma;
        double u = (sc * inv + 0.5) * FACE - 0.5, v = (tc * inv + 0.5) * FACE - 0.5;
        int x0 = (int) Math.floor(u), y0 = (int) Math.floor(v);
        int wx = (int) ((u - x0) * 256), wy = (int) ((v - y0) * 256);
        int x1 = Math.min(FACE - 1, Math.max(0, x0 + 1)), y1 = Math.min(FACE - 1, Math.max(0, y0 + 1));
        x0 = Math.min(FACE - 1, Math.max(0, x0));
        y0 = Math.min(FACE - 1, Math.max(0, y0));
        int[] px = f[face];
        int top = lerp8(px[y0 * FACE + x0], px[y0 * FACE + x1], wx);
        int bot = lerp8(px[y1 * FACE + x0], px[y1 * FACE + x1], wx);
        return lerp8(top, bot, wy);
    }

    private static int lerp8(int a, int b, int w) {
        int rb = (((a & 0xFF00FF) * (256 - w) + (b & 0xFF00FF) * w) >>> 8) & 0xFF00FF;
        int g = (((a & 0x00FF00) * (256 - w) + (b & 0x00FF00) * w) >>> 8) & 0x00FF00;
        return rb | g;
    }

    // =====================================================================================================
    //  baking
    // =====================================================================================================

    public static SkyBake bake(Spec s) {
        SkyBake b = new SkyBake();
        Ctx c = new Ctx(s);
        for (int f = 0; f < 6; f++) b.faces[f] = new int[FACE * FACE];
        int solid = pack(c.hor[0], c.hor[1], c.hor[2]);
        java.util.Arrays.fill(b.faces[3], solid);
        if (s.aurora()) {
            b.layer = new int[6][];
            for (int f = 0; f < 6; f++) b.layer[f] = new int[FACE * FACE];
        }
        final SkyBake fb = b;
        for (int f = 0; f < 6; f++) {
            if (f == 3) continue;
            final int face = f;
            IntStream.range(0, FACE).parallel().forEach(j -> {
                double[] o = new double[3];
                double t = ((j + 0.5) / FACE) * 2 - 1;
                for (int i = 0; i < FACE; i++) {
                    double sx = ((i + 0.5) / FACE) * 2 - 1;
                    double x, y, z;
                    switch (face) {
                        case 0 -> { x = 1; z = -sx; y = -t; }
                        case 1 -> { x = -1; z = sx; y = -t; }
                        case 2 -> { y = 1; x = sx; z = t; }
                        case 4 -> { z = 1; x = sx; y = -t; }
                        default -> { z = -1; x = -sx; y = -t; }
                    }
                    double l = Math.sqrt(x * x + y * y + z * z);
                    x /= l; y /= l; z /= l;
                    if (y < -0.04) { fb.faces[face][j * FACE + i] = solid; continue; }
                    shade(c, x, y, z, o);
                    fb.faces[face][j * FACE + i] = pack(o[0], o[1], o[2]);
                    if (fb.layer != null) {
                        auroraLayer(x, y, z, o);
                        fb.layer[face][j * FACE + i] = pack(o[0], o[1], o[2]);
                    }
                }
            });
            if (s.stars() > 0) stars(b.faces[f], f, s.stars());
        }
        return b;
    }

    private static final class Ctx {
        final Spec s;
        final double[] top, mid, hor, glow, lit, dark, nA, nB;
        Ctx(Spec s) {
            this.s = s;
            top = rgb(s.top()); mid = rgb(s.mid()); hor = rgb(s.horizon()); glow = rgb(s.glow());
            lit = rgb(s.lit()); dark = rgb(s.dark()); nA = rgb(s.nA()); nB = rgb(s.nB());
        }
    }

    private static void shade(Ctx c, double x, double y, double z, double[] o) {
        switch (c.s.style()) {
            case SUNSET -> sunset(c, x, y, z, o);
            case NEBULA -> nebula(c, x, y, z, o);
            case STORM -> storm(c, x, y, z, o);
            default -> night(c, x, y, z, o);
        }
        o[0] = clamp01(o[0]); o[1] = clamp01(o[1]); o[2] = clamp01(o[2]);
    }

    // ---------- sunset: sun glow + long streaky clouds lit from the sun ----------
    private static void sunset(Ctx c, double x, double y, double z, double[] o) {
        double yy = Math.max(y, 0);
        double sd = (x * SX + y * SY + z * SZ) / SL;
        grad(c, Math.pow(yy, 0.42), o);

        double halo = Math.exp(-(1 - sd) * 6.0), mid = Math.exp(-(1 - sd) * 24.0), core = Math.exp(-(1 - sd) * 150.0);
        double hz = 1 - smooth(0.0, 0.40, yy);
        add(o, c.glow, halo * 0.30 * (0.35 + 0.65 * hz) + mid * 0.30);

        // cloud plane (perspective: streaks bunch up and converge towards the horizon)
        double k = 1.0 / (yy + 0.17);
        double px = x * k, pz = z * k;
        double u = px * 0.80 + pz * 0.60, w = -px * 0.60 + pz * 0.80;
        double q1 = fbm(u * 0.30 + 3.1, w * 0.70, 0.7, 4), q2 = fbm(u * 0.30, w * 0.70 + 9.2, 1.3, 4);
        double d = fbm(u * 0.17 + q1 * 1.5, w * 1.20 + q2 * 1.2, 2.9, 7);
        d = 0.5 + d * 0.5 * 1.5;
        double dens = smooth(0.42, 0.70, d) * smooth(0.0, 0.06, yy) * (1 - 0.55 * smooth(0.70, 1.0, yy));

        // light: compare density with density a little towards the sun
        double su = (SX * 0.80 + SZ * 0.60) / SL, sw = (-SX * 0.60 + SZ * 0.80) / SL;
        double l1 = fbm(u * 0.17 + q1 * 1.5, w * 1.20 + q2 * 1.2, 2.9, 3);
        double l2 = fbm((u + su * 0.10) * 0.17 + q1 * 1.5, (w + sw * 0.10) * 1.20 + q2 * 1.2, 2.9, 3);
        double lit = clamp01(0.42 + (l1 - l2) * 9.0);
        double prox = Math.pow(Math.max(0, sd), 2.5);
        double[] cc = {0, 0, 0};
        mixTo(c.dark, c.lit, clamp01(lit * lit * 0.9 + prox * 0.5), cc);
        add(cc, c.glow, prox * 0.50 * lit);
        mixInto(o, cc, dens * 0.95);

        add(o, c.glow, core * 1.6 * (1 - dens * 0.75));
        // horizon haze
        mixInto(o, new double[]{c.hor[0] * (0.9 + 0.5 * halo), c.hor[1] * (0.9 + 0.4 * halo), c.hor[2] * (0.95 + 0.3 * halo)},
                (1 - smooth(0.0, 0.07, yy)) * 0.65);
    }

    // ---------- nebula: dark sky with glowing, wispy, colourful gas clouds and lots of stars ----------
    private static final double BX, BY, BZ;
    static {
        double x = 0.30, y = 0.80, z = 0.52, l = Math.sqrt(x * x + y * y + z * z);
        BX = x / l; BY = y / l; BZ = z / l;
    }

    private static void nebula(Ctx c, double x, double y, double z, double[] o) {
        double yy = Math.max(y, 0);
        grad(c, Math.pow(yy, 0.38), o);
        double band = x * BX + y * BY + z * BZ;
        double env = 0.30 + 0.70 * Math.exp(-(band * band) / 0.16);

        double q1 = fbm(x * 2.0, y * 2.0, z * 2.0, 4), q2 = fbm(x * 2.0 + 5.2, y * 2.0 + 1.3, z * 2.0 + 8.1, 4);
        double n = 0.5 + 0.5 * fbm(x * 2.6 + q1 * 1.7, y * 2.6 + q2 * 1.7, z * 2.6 + 3.3, 6) * 1.6;
        double cloud = smooth(0.42, 0.85, n) * env;
        double hue = 0.5 + 0.5 * fbm(x * 2.3 + 11.0, y * 2.3, z * 2.3 + 4.0, 3) * 2.4;
        double[] gas = new double[3];
        mixTo(c.nA, c.nB, clamp01(hue), gas);
        // third colour (blue) in the thinner parts
        mixInto(gas, c.glow, smooth(0.30, 0.85, 0.5 + 0.5 * fbm(x * 1.4 + 2.0, y * 1.4 + 6.0, z * 1.4, 3) * 2.2) * 0.85);

        // bright filaments
        double r = 1 - Math.abs(fbm(x * 5.0 + q1 * 2.2, y * 5.0 + q2 * 2.2, z * 5.0 + 7.7, 5));
        double ridge = Math.pow(clamp01(r), 4.0);
        // dark dust lanes
        double dust = smooth(0.52, 0.78, 0.5 + 0.5 * fbm(x * 4.2 + q2 * 1.5, y * 4.2, z * 4.2 + q1 * 1.5, 4) * 1.5);

        double a = cloud * 0.92;
        o[0] = o[0] * (1 - a * 0.6) + gas[0] * a * 0.95;
        o[1] = o[1] * (1 - a * 0.6) + gas[1] * a * 0.95;
        o[2] = o[2] * (1 - a * 0.6) + gas[2] * a * 0.95;
        double rg = ridge * (0.25 + cloud) * 0.85 * env;
        o[0] += (gas[0] * 0.6 + 0.35) * rg; o[1] += (gas[1] * 0.6 + 0.25) * rg; o[2] += (gas[2] * 0.6 + 0.4) * rg;
        double dk = dust * env * 0.65;
        o[0] *= 1 - dk; o[1] *= 1 - dk; o[2] *= 1 - dk;

        // glowing horizon
        double hg = Math.exp(-yy * 7.5);
        add(o, c.nB, hg * 0.30);
        add(o, c.glow, hg * 0.22);
    }

    // ---------- storm: dark blue sky with big white volumetric clouds ----------
    private static void storm(Ctx c, double x, double y, double z, double[] o) {
        double yy = Math.max(y, 0);
        grad(c, Math.pow(yy, 0.5), o);
        double k = 1.0 / (yy + 0.15);
        double px = x * k, pz = z * k;

        double q1 = fbm(px * 0.20, pz * 0.20, 0.3, 3), q2 = fbm(px * 0.20 + 7.7, pz * 0.20, 1.1, 3);
        double wx = px * 0.30 + q1 * 0.9, wz = pz * 0.30 + q2 * 0.9;
        double d = 0.5 + 0.5 * fbm(wx, wz, 1.9, 8) * 1.45;               // billowy cloud mass, lots of fine detail
        double s = 0.5 + 0.5 * fbm(px * 0.10 + q1 * 1.1, pz * 0.80 + q2 * 0.7, 5.5, 6) * 1.5; // thin streaky cirrus

        double dens = smooth(0.46, 0.64, d);
        double wisp = smooth(0.50, 0.84, s) * 0.55;
        double cov = clamp01(Math.max(dens, wisp));
        double fade = smooth(0.0, 0.05, yy) * (1 - 0.30 * smooth(0.8, 1.0, yy));
        cov *= fade;

        // light from the upper left: compare the detailed density with a slightly shifted copy
        double l1 = fbm(wx * 2.0, wz * 2.0, 1.9, 5);
        double l2 = fbm((wx + 0.07) * 2.0, (wz - 0.05) * 2.0, 1.9, 5);
        double lit = clamp01(0.48 + (l1 - l2) * 9.0);
        double inner = smooth(0.50, 0.80, d);                // thick middles are shadowed, thin edges catch the light
        double shade = clamp01(lit * (1.0 - 0.60 * inner) + 0.10 + 0.25 * (1 - inner));
        double[] cc = new double[3];
        mixTo(c.dark, c.lit, shade, cc);
        double edge = dens * (1 - smooth(0.52, 0.76, d));    // silver lining on thin edges
        add(cc, c.glow, edge * 0.45 * lit);
        mixInto(o, cc, cov * 0.97);
        mixInto(o, new double[]{c.hor[0], c.hor[1], c.hor[2]}, (1 - smooth(0.0, 0.10, yy)) * 0.55);
    }

    // ---------- night: gradient + faint milky way + (optional) dim clouds; stars are added afterwards ----------
    private static void night(Ctx c, double x, double y, double z, double[] o) {
        double yy = Math.max(y, 0);
        grad(c, Math.pow(yy, 0.5), o);
        if (c.s.nA() != 0) {
            double band = x * BX + y * BY + z * BZ;
            double env = Math.exp(-(band * band) / 0.05);
            double q = fbm(x * 3, y * 3, z * 3, 4);
            double m = smooth(0.35, 0.8, 0.5 + 0.5 * fbm(x * 4 + q, y * 4, z * 4 + q, 5) * 1.6) * env;
            double[] gas = new double[3];
            mixTo(c.nA, c.nB, 0.5 + 0.5 * Math.sin(x * 4 + z * 5), gas);
            mixInto(o, gas, m * 0.55);
        }
        if (c.s.lit() != 0) {
            double k = 1.0 / (yy + 0.2);
            double px = x * k, pz = z * k;
            double q = fbm(px * 0.2, pz * 0.2, 4.4, 3);
            double d = 0.5 + 0.5 * fbm(px * 0.3 + q * 1.5, pz * 0.55 + q, 2.2, 5) * 1.7;
            double cov = smooth(0.50, 0.78, d) * smooth(0.0, 0.08, yy) * 0.8;
            double[] cc = new double[3];
            mixTo(c.dark, c.lit, clamp01(0.3 + 0.5 * Math.exp(-yy * 3)), cc);
            mixInto(o, cc, cov);
        }
    }

    // ---------- aurora curtains (premultiplied glow, added on top; slowly rotated at runtime) ----------
    private static void auroraLayer(double x, double y, double z, double[] o) {
        double el = Math.asin(Math.max(-1, Math.min(1, y)));
        double cl = Math.max(0.05, Math.cos(el));
        double hx = x / cl, hz = z / cl;                  // seamless around the compass
        double base = 0.20 + 0.07 * fbm(hx * 1.4, 0.5, hz * 1.4, 3);
        double env = smooth(base - 0.07, base + 0.04, el) * Math.exp(-Math.max(0, el - base - 0.05) * 3.4);
        double ray = 0.5 + 0.5 * fbm(hx * 9.0, el * 1.8, hz * 9.0, 4) * 1.6;
        ray = Math.pow(clamp01(ray), 2.0);
        double fine = 0.5 + 0.5 * fbm(hx * 26.0, el * 3.0, hz * 26.0 + 3.0, 2);
        double mask = smooth(0.20, 0.60, 0.5 + 0.5 * fbm(hx * 2.2 + 4.0, 0.0, hz * 2.2, 3) * 1.5);
        double amt = env * (ray * (0.55 + 0.45 * fine)) * mask * 1.15;
        double t = clamp01((el - 0.20) / 0.55);
        double[] g = {0.17, 1.0, 0.63}, v = {0.42, 0.36, 1.0}, p = {1.0, 0.35, 0.75};
        double[] col = new double[3];
        mixTo(g, v, smooth(0.15, 0.7, t), col);
        mixInto(col, p, smooth(0.75, 1.0, t) * 0.5);
        o[0] = col[0] * amt; o[1] = col[1] * amt; o[2] = col[2] * amt;
    }

    // ---------- stars baked into the cube (tiny, a few brighter ones with a soft cross) ----------
    private static void stars(int[] face, int f, double density) {
        for (int j = 0; j < FACE; j++) {
            double t = ((j + 0.5) / FACE) * 2 - 1;
            for (int i = 0; i < FACE; i++) {
                double s = ((i + 0.5) / FACE) * 2 - 1;
                // texels near a cube corner cover less sky, so thin them out to keep the density even
                double p = density * Math.pow(1 + s * s + t * t, -1.5);
                double h = hash(f, i, j);
                if (h >= p) continue;
                double hb = hash(f + 11, i, j);
                double hc = hash(f + 23, i, j);
                double b = 0.30 + 0.70 * hb * hb * hb;
                int tint = hc < 0.25 ? 0xC8DCFF : hc > 0.80 ? 0xFFE2B8 : 0xFFFFFF;
                put(face, i, j, tint, b);
                if (b > 0.62) {
                    put(face, i + 1, j, tint, b * 0.33); put(face, i - 1, j, tint, b * 0.33);
                    put(face, i, j + 1, tint, b * 0.33); put(face, i, j - 1, tint, b * 0.33);
                }
            }
        }
    }

    private static void put(int[] face, int i, int j, int tint, double b) {
        if (i < 0 || j < 0 || i >= FACE || j >= FACE) return;
        int c = face[j * FACE + i];
        int r = Math.min(255, ((c >> 16) & 255) + (int) (((tint >> 16) & 255) * b));
        int g = Math.min(255, ((c >> 8) & 255) + (int) (((tint >> 8) & 255) * b));
        int bl = Math.min(255, (c & 255) + (int) ((tint & 255) * b));
        face[j * FACE + i] = (r << 16) | (g << 8) | bl;
    }

    private static double hash(int f, int i, int j) {
        long h = f * 0x9E3779B97F4A7C15L ^ (i * 0xBF58476D1CE4E5B9L) ^ (j * 0x94D049BB133111EBL);
        h ^= h >>> 30; h *= 0xBF58476D1CE4E5B9L; h ^= h >>> 27; h *= 0x94D049BB133111EBL; h ^= h >>> 31;
        return (h >>> 11) * (1.0 / (1L << 53));
    }

    // =====================================================================================================
    //  colour + noise helpers
    // =====================================================================================================

    private static double[] rgb(int c) {
        return new double[]{((c >> 16) & 255) / 255.0, ((c >> 8) & 255) / 255.0, (c & 255) / 255.0};
    }

    private static int pack(double r, double g, double b) {
        return ((int) (clamp01(r) * 255 + 0.5) << 16) | ((int) (clamp01(g) * 255 + 0.5) << 8) | (int) (clamp01(b) * 255 + 0.5);
    }

    private static double clamp01(double v) { return v < 0 ? 0 : Math.min(v, 1); }

    private static double smooth(double a, double b, double x) {
        double t = clamp01((x - a) / (b - a));
        return t * t * (3 - 2 * t);
    }

    /** horizon (g = 0) -> mid (0.5) -> top (1) */
    private static void grad(Ctx c, double g, double[] o) {
        double t = g < 0.5 ? g / 0.5 : (g - 0.5) / 0.5;
        t = t * t * (3 - 2 * t);
        double[] a = g < 0.5 ? c.hor : c.mid, b = g < 0.5 ? c.mid : c.top;
        o[0] = a[0] + (b[0] - a[0]) * t; o[1] = a[1] + (b[1] - a[1]) * t; o[2] = a[2] + (b[2] - a[2]) * t;
    }

    private static void mixTo(double[] a, double[] b, double t, double[] out) {
        out[0] = a[0] + (b[0] - a[0]) * t; out[1] = a[1] + (b[1] - a[1]) * t; out[2] = a[2] + (b[2] - a[2]) * t;
    }

    private static void mixInto(double[] o, double[] b, double t) {
        o[0] += (b[0] - o[0]) * t; o[1] += (b[1] - o[1]) * t; o[2] += (b[2] - o[2]) * t;
    }

    private static void add(double[] o, double[] c, double k) {
        o[0] += c[0] * k; o[1] += c[1] * k; o[2] += c[2] * k;
    }

    // improved Perlin noise
    private static final int[] P = new int[512];
    static {
        int[] p = new int[256];
        for (int i = 0; i < 256; i++) p[i] = i;
        Random r = new Random(20261206L);
        for (int i = 255; i > 0; i--) { int j = r.nextInt(i + 1); int t = p[i]; p[i] = p[j]; p[j] = t; }
        for (int i = 0; i < 512; i++) P[i] = p[i & 255];
    }

    private static double fade(double t) { return t * t * t * (t * (t * 6 - 15) + 10); }
    private static double lerp(double t, double a, double b) { return a + t * (b - a); }

    private static double grad(int h, double x, double y, double z) {
        h &= 15;
        double u = h < 8 ? x : y, v = h < 4 ? y : (h == 12 || h == 14 ? x : z);
        return ((h & 1) == 0 ? u : -u) + ((h & 2) == 0 ? v : -v);
    }

    private static double noise(double x, double y, double z) {
        double fx = Math.floor(x), fy = Math.floor(y), fz = Math.floor(z);
        int X = (int) fx & 255, Y = (int) fy & 255, Z = (int) fz & 255;
        x -= fx; y -= fy; z -= fz;
        double u = fade(x), v = fade(y), w = fade(z);
        int A = P[X] + Y, AA = P[A] + Z, AB = P[A + 1] + Z, B = P[X + 1] + Y, BA = P[B] + Z, BB = P[B + 1] + Z;
        return lerp(w,
                lerp(v, lerp(u, grad(P[AA], x, y, z), grad(P[BA], x - 1, y, z)),
                        lerp(u, grad(P[AB], x, y - 1, z), grad(P[BB], x - 1, y - 1, z))),
                lerp(v, lerp(u, grad(P[AA + 1], x, y, z - 1), grad(P[BA + 1], x - 1, y, z - 1)),
                        lerp(u, grad(P[AB + 1], x, y - 1, z - 1), grad(P[BB + 1], x - 1, y - 1, z - 1))));
    }

    /** Fractal noise, roughly -1..1 (usually within +-0.6). */
    private static double fbm(double x, double y, double z, int octaves) {
        double sum = 0, amp = 0.5;
        for (int i = 0; i < octaves; i++) {
            sum += amp * noise(x, y, z);
            x = x * 2.03 + 17.1; y = y * 2.03 + 3.7; z = z * 2.03 + 9.3;
            amp *= 0.5;
        }
        return sum * 1.7;
    }
}
