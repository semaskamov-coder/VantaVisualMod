package org.vanta.visual;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import net.minecraft.client.gl.GpuSampler;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.util.Identifier;

import java.awt.*;
import java.awt.geom.Area;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * VantaVisual Pro Renderer (Fabric 1.21.11).
 * 2x-supersampled textures with exact dimensions (ZERO 9-slice bugs!).
 * Supports vector shapes inspired by Rain Visuals, Fever Visual & Rival Visuals:
 * Orb, Sparkle, Heart, Star, Bolt, Crown, Snowflake, Ring + crisp UI icons & smooth system fonts.
 */
public final class VantaRender {
    private static final int SCALE = 4;
    private static final int TEXT_SCALE = 3;
    private static final int MAX_RECT_CACHE = 380;
    private static final int MAX_TEXT_CACHE = 640;

    private static Identifier circleTex;
    private static Identifier ringTex;
    private static Identifier glowTex;
    private static Identifier logoTex;
    private static Identifier customCrosshairTex;
    private static Identifier customCrosshairShadowTex;
    private static Identifier lineTex;
    private static Identifier thinRingTex;
    private static final Map<String, Identifier> SHAPE_CACHE = new HashMap<>();
    private static final Map<String, Identifier> ICON_CACHE = new HashMap<>();

    private static final Map<Long, Identifier> RECT_CACHE = new LinkedHashMap<>(128, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, Identifier> eldest) {
            if (size() > MAX_RECT_CACHE) {
                destroyQuietly(eldest.getValue());
                return true;
            }
            return false;
        }
    };

    private static final Map<Long, Identifier> OUTLINE_CACHE = new LinkedHashMap<>(128, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, Identifier> eldest) {
            if (size() > MAX_RECT_CACHE) {
                destroyQuietly(eldest.getValue());
                return true;
            }
            return false;
        }
    };

    private static final String FONT_NAME = pickSmoothFont();
    private static final Map<String, CachedText> TEXT_CACHE = new LinkedHashMap<>(128, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, CachedText> eldest) {
            if (size() > MAX_TEXT_CACHE) {
                destroyQuietly(eldest.getValue().id);
                return true;
            }
            return false;
        }
    };

    private static int texCounter = 0;

    private VantaRender() {}

    private static void destroyQuietly(Identifier id) {
        try {
            MinecraftClient.getInstance().getTextureManager().destroyTexture(id);
        } catch (Exception ignored) {}
    }

    private static String pickSmoothFont() {
        try {
            String[] available = GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames();
            String[] preferred = {"Segoe UI", "Inter", "Montserrat", "Roboto", "Verdana", "Arial", "SansSerif"};
            for (String p : preferred) {
                for (String a : available) {
                    if (a.equalsIgnoreCase(p)) return a;
                }
            }
        } catch (Exception ignored) {}
        return "SansSerif";
    }

    private static Identifier registerBuffered(String prefix, BufferedImage bi) {
        int w = bi.getWidth();
        int h = bi.getHeight();
        NativeImage ni = new NativeImage(w, h, false);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                ni.setColorArgb(x, y, bi.getRGB(x, y));
            }
        }
        Identifier id = Identifier.of("vantavisual", prefix + "_" + (texCounter++));
        SmoothTexture tex = new SmoothTexture(id, ni);
        MinecraftClient.getInstance().getTextureManager().registerTexture(id, tex);
        return id;
    }

    /**
     * Minecraft 1.21.11 defaults NativeImageBackedTexture to FilterMode.NEAREST,
     * which causes jagged staircases & pixelated text even on 4x supersampled images.
     * Forcing FilterMode.LINEAR enables smooth GPU bilinear filtering everywhere.
     */
    private static final class SmoothTexture extends NativeImageBackedTexture {
        SmoothTexture(Identifier id, NativeImage image) {
            super(() -> id.toString(), image);
            this.sampler = RenderSystem.getSamplerCache().get(FilterMode.LINEAR);
        }

        @Override
        public GpuSampler getSampler() {
            return RenderSystem.getSamplerCache().get(FilterMode.LINEAR);
        }
    }

    private static Graphics2D aa(BufferedImage bi) {
        Graphics2D g = bi.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        return g;
    }

    private static long packKey(int w, int h, int r) {
        return (((long) (w & 0xFFFF)) << 32) | (((long) (h & 0xFFFF)) << 16) | (r & 0xFFFF);
    }

    private static Identifier getRectTex(int w, int h, int r) {
        int rr = Math.max(1, Math.min(r, Math.min(w, h) / 2));
        long key = packKey(w, h, rr);
        Identifier existing = RECT_CACHE.get(key);
        if (existing != null) return existing;

        int sc = (w > 220 || h > 220) ? 2 : SCALE;
        int sw = Math.max(4, w * sc);
        int sh = Math.max(4, h * sc);
        int sr = rr * sc;
        BufferedImage bi = new BufferedImage(sw, sh, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = aa(bi);
        g.setColor(Color.WHITE);
        g.fillRoundRect(0, 0, sw, sh, sr * 2, sr * 2);
        g.dispose();

        Identifier id = registerBuffered("rr", bi);
        RECT_CACHE.put(key, id);
        return id;
    }

    private static Identifier getOutlineTex(int w, int h, int r) {
        int rr = Math.max(1, Math.min(r, Math.min(w, h) / 2));
        long key = packKey(w, h, rr);
        Identifier existing = OUTLINE_CACHE.get(key);
        if (existing != null) return existing;

        int sc = (w > 220 || h > 220) ? 2 : SCALE;
        int sw = Math.max(4, w * sc);
        int sh = Math.max(4, h * sc);
        int sr = rr * sc;
        BufferedImage bi = new BufferedImage(sw, sh, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = aa(bi);
        g.setColor(Color.WHITE);
        g.setStroke(new BasicStroke(sc == 4 ? 6.0f : 3.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        int inset = sc == 4 ? 3 : 2;
        g.drawRoundRect(inset, inset, sw - inset * 2 - 1, sh - inset * 2 - 1, sr * 2, sr * 2);
        g.dispose();

        Identifier id = registerBuffered("ro", bi);
        OUTLINE_CACHE.put(key, id);
        return id;
    }

    private static Identifier getCircleTex() {
        if (circleTex == null) {
            int s = 256;
            BufferedImage bi = new BufferedImage(s, s, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = aa(bi);
            g.setColor(Color.WHITE);
            g.fillOval(2, 2, s - 4, s - 4);
            g.dispose();
            circleTex = registerBuffered("circle", bi);
        }
        return circleTex;
    }

    private static Identifier getRingTex() {
        if (ringTex == null) {
            int s = 256;
            BufferedImage bi = new BufferedImage(s, s, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = aa(bi);
            g.setColor(Color.WHITE);
            g.setStroke(new BasicStroke(14.0f));
            g.drawOval(12, 12, s - 24, s - 24);
            g.dispose();
            ringTex = registerBuffered("ring", bi);
        }
        return ringTex;
    }

    private static Identifier getGlowTex() {
        if (glowTex == null) {
            int s = 192;
            BufferedImage bi = new BufferedImage(s, s, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = aa(bi);
            float c = s * 0.5f;
            RadialGradientPaint rg = new RadialGradientPaint(
                    c, c, c,
                    new float[]{0.0f, 0.22f, 0.55f, 1.0f},
                    new Color[]{
                            new Color(255, 255, 255, 255),
                            new Color(255, 255, 255, 190),
                            new Color(255, 255, 255, 55),
                            new Color(255, 255, 255, 0)
                    }
            );
            g.setPaint(rg);
            g.fillRect(0, 0, s, s);
            g.dispose();
            glowTex = registerBuffered("glow", bi);
        }
        return glowTex;
    }

    /** Векторные формы партиклов в стиле Rain Visuals / Fever Visual / Rival Visuals */
    private static Identifier getShapeTex(String key) {
        return SHAPE_CACHE.computeIfAbsent(key.toLowerCase(), k -> {
            int s = 192;
            float c = s * 0.5f;
            BufferedImage bi = new BufferedImage(s, s, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = aa(bi);

            // Мягкая аура позади формы
            RadialGradientPaint rg = new RadialGradientPaint(
                    c, c, c * 0.85f,
                    new float[]{0.0f, 0.5f, 1.0f},
                    new Color[]{new Color(255, 255, 255, 165), new Color(255, 255, 255, 45), new Color(255, 255, 255, 0)}
            );
            g.setPaint(rg);
            g.fillOval(0, 0, s, s);

            g.setColor(Color.WHITE);
            g.setStroke(new BasicStroke(12.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            switch (k) {
                case "sparkle" -> {
                    Path2D.Double star = new Path2D.Double();
                    float r = s * 0.44f, inn = s * 0.11f;
                    star.moveTo(c, c - r);
                    star.lineTo(c + inn, c - inn);
                    star.lineTo(c + r, c);
                    star.lineTo(c + inn, c + inn);
                    star.lineTo(c, c + r);
                    star.lineTo(c - inn, c + inn);
                    star.lineTo(c - r, c);
                    star.lineTo(c - inn, c - inn);
                    star.closePath();
                    g.fill(star);
                }
                case "heart" -> {
                    Path2D.Double h = new Path2D.Double();
                    h.moveTo(c, s * 0.78);
                    h.curveTo(s * 0.10, s * 0.54, s * 0.12, s * 0.18, c, s * 0.34);
                    h.curveTo(s * 0.88, s * 0.18, s * 0.90, s * 0.54, c, s * 0.78);
                    h.closePath();
                    g.fill(h);
                }
                case "star" -> {
                    Path2D.Double st = new Path2D.Double();
                    double outer = s * 0.42, inner = s * 0.19;
                    for (int i = 0; i < 10; i++) {
                        double ang = -Math.PI / 2.0 + i * Math.PI / 5.0;
                        double rad = (i % 2 == 0) ? outer : inner;
                        double px = c + Math.cos(ang) * rad;
                        double py = c + Math.sin(ang) * rad;
                        if (i == 0) st.moveTo(px, py); else st.lineTo(px, py);
                    }
                    st.closePath();
                    g.fill(st);
                }
                case "bolt" -> {
                    Path2D.Double b = new Path2D.Double();
                    b.moveTo(s * 0.55, s * 0.12);
                    b.lineTo(s * 0.24, s * 0.54);
                    b.lineTo(s * 0.48, s * 0.54);
                    b.lineTo(s * 0.40, s * 0.88);
                    b.lineTo(s * 0.76, s * 0.43);
                    b.lineTo(s * 0.52, s * 0.43);
                    b.closePath();
                    g.fill(b);
                }
                case "crown" -> {
                    Path2D.Double cr = new Path2D.Double();
                    cr.moveTo(s * 0.16, s * 0.70);
                    cr.lineTo(s * 0.14, s * 0.30);
                    cr.lineTo(s * 0.34, s * 0.48);
                    cr.lineTo(c, s * 0.22);
                    cr.lineTo(s * 0.66, s * 0.48);
                    cr.lineTo(s * 0.86, s * 0.30);
                    cr.lineTo(s * 0.84, s * 0.70);
                    cr.closePath();
                    g.fill(cr);
                }
                case "snowflake" -> {
                    for (int i = 0; i < 6; i++) {
                        double a = i * Math.PI / 3.0;
                        int x2 = (int) Math.round(c + Math.cos(a) * s * 0.38);
                        int y2 = (int) Math.round(c + Math.sin(a) * s * 0.38);
                        g.drawLine((int) c, (int) c, x2, y2);
                    }
                    g.fillOval((int) (c - 12), (int) (c - 12), 24, 24);
                }
                case "ring" -> {
                    g.setStroke(new BasicStroke(13.5f));
                    g.drawOval(32, 32, s - 64, s - 64);
                }
                default -> { // orb
                    g.fillOval(44, 44, s - 88, s - 88);
                }
            }
            g.dispose();
            return registerBuffered("shp_" + k, bi);
        });
    }

    private static Identifier getLogoTex() {
        if (logoTex == null) {
            int s = 192;
            BufferedImage bi = new BufferedImage(s, s, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = aa(bi);
            g.scale(2.0, 2.0);
            g.setColor(Color.WHITE);
            Path2D.Double left = new Path2D.Double();
            left.moveTo(14, 18); left.lineTo(34, 18); left.lineTo(54, 78); left.lineTo(40, 78); left.closePath();
            g.fill(left);
            g.setColor(new Color(255, 255, 255, 195));
            Path2D.Double right = new Path2D.Double();
            right.moveTo(62, 18); right.lineTo(82, 18); right.lineTo(54, 78); right.lineTo(44, 56); right.closePath();
            g.fill(right);
            g.dispose();
            logoTex = registerBuffered("logo", bi);
        }
        return logoTex;
    }

    private static Identifier getIconTex(String key) {
        return ICON_CACHE.computeIfAbsent(key, k -> {
            int s = 128;
            BufferedImage bi = new BufferedImage(s, s, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = aa(bi);
            g.scale(2.0, 2.0);
            g.setColor(Color.WHITE);
            g.setStroke(new BasicStroke(4.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            switch (k) {
                case "visuals" -> {
                    g.drawArc(8, 16, 48, 32, 0, 180);
                    g.drawArc(8, 16, 48, 32, 180, 180);
                    g.fillOval(24, 24, 16, 16);
                }
                case "combat" -> {
                    g.drawOval(14, 14, 36, 36);
                    g.drawLine(32, 6, 32, 18);
                    g.drawLine(32, 46, 32, 58);
                    g.drawLine(6, 32, 18, 32);
                    g.drawLine(46, 32, 58, 32);
                    g.fillOval(27, 27, 10, 10);
                }
                case "hud" -> {
                    g.drawRoundRect(10, 10, 18, 18, 5, 5);
                    g.drawRoundRect(36, 10, 18, 18, 5, 5);
                    g.drawRoundRect(10, 36, 18, 18, 5, 5);
                    g.drawRoundRect(36, 36, 18, 18, 5, 5);
                }
                case "player" -> {
                    Path2D.Double bolt = new Path2D.Double();
                    bolt.moveTo(35, 8); bolt.lineTo(14, 35); bolt.lineTo(30, 35);
                    bolt.lineTo(27, 56); bolt.lineTo(50, 29); bolt.lineTo(34, 29);
                    bolt.closePath();
                    g.fill(bolt);
                }
                case "config" -> {
                    g.drawLine(12, 20, 52, 20);
                    g.drawLine(12, 32, 52, 32);
                    g.drawLine(12, 44, 52, 44);
                    g.fillOval(18, 14, 12, 12);
                    g.fillOval(36, 26, 12, 12);
                    g.fillOval(22, 38, 12, 12);
                }
                case "search" -> {
                    g.drawOval(12, 12, 28, 28);
                    g.drawLine(36, 36, 52, 52);
                }
                case "sun" -> {
                    g.fillOval(20, 20, 24, 24);
                    for (int i = 0; i < 8; i++) {
                        double a = i * Math.PI / 4.0;
                        g.drawLine((int) Math.round(32 + Math.cos(a) * 18), (int) Math.round(32 + Math.sin(a) * 18),
                                (int) Math.round(32 + Math.cos(a) * 24), (int) Math.round(32 + Math.sin(a) * 24));
                    }
                }
                case "moon" -> {
                    Area moon = new Area(new Ellipse2D.Double(12, 12, 40, 40));
                    moon.subtract(new Area(new Ellipse2D.Double(24, 8, 36, 36)));
                    g.fill(moon);
                }
                default -> g.fillOval(16, 16, 32, 32);
            }
            g.dispose();
            return registerBuffered("icon_" + k, bi);
        });
    }

    // ===================== PUBLIC DRAW API =====================
    public static void drawRoundedRect(DrawContext ctx, int x, int y, int w, int h, int r, int argb) {
        if (w <= 0 || h <= 0 || ((argb >>> 24) & 0xFF) == 0) return;
        Identifier tex = getRectTex(w, h, r);
        ctx.drawTexture(RenderPipelines.GUI_TEXTURED, tex, x, y, 0f, 0f, w, h, w, h, argb);
    }

    public static void drawRoundedOutline(DrawContext ctx, int x, int y, int w, int h, int r, int argb) {
        if (w <= 2 || h <= 2 || ((argb >>> 24) & 0xFF) == 0) return;
        Identifier tex = getOutlineTex(w, h, r);
        ctx.drawTexture(RenderPipelines.GUI_TEXTURED, tex, x, y, 0f, 0f, w, h, w, h, argb);
    }

    public static void drawCircle(DrawContext ctx, float cx, float cy, float radius, int argb) {
        int d = Math.max(2, Math.round(radius * 2f));
        ctx.drawTexture(RenderPipelines.GUI_TEXTURED, getCircleTex(),
                Math.round(cx - radius), Math.round(cy - radius), 0f, 0f, d, d, d, d, argb);
    }

    public static void drawRing(DrawContext ctx, float cx, float cy, float radius, int argb) {
        int d = Math.max(4, Math.round(radius * 2f));
        ctx.drawTexture(RenderPipelines.GUI_TEXTURED, getRingTex(),
                Math.round(cx - radius), Math.round(cy - radius), 0f, 0f, d, d, d, d, argb);
    }

    public static void drawGlow(DrawContext ctx, float cx, float cy, float radius, int argb) {
        if (radius <= 0.5f || ((argb >>> 24) & 0xFF) == 0) return;
        int d = Math.max(2, Math.round(radius * 2f));
        ctx.drawTexture(RenderPipelines.GUI_TEXTURED, getGlowTex(),
                Math.round(cx - radius), Math.round(cy - radius), 0f, 0f, d, d, d, d, argb);
    }

    public static void drawSparkle(DrawContext ctx, float cx, float cy, float radius, int argb) {
        drawShape(ctx, "sparkle", cx, cy, radius, argb);
    }

    public static void drawShape(DrawContext ctx, String shape, float cx, float cy, float radius, int argb) {
        if (radius <= 0.5f || ((argb >>> 24) & 0xFF) == 0) return;
        int d = Math.max(2, Math.round(radius * 2f));
        ctx.drawTexture(RenderPipelines.GUI_TEXTURED, getShapeTex(shape),
                Math.round(cx - radius), Math.round(cy - radius), 0f, 0f, d, d, d, d, argb);
    }

    public static void drawLogo(DrawContext ctx, int x, int y, int size, int argb) {
        ctx.drawTexture(RenderPipelines.GUI_TEXTURED, getLogoTex(), x, y, 0f, 0f, size, size, size, size, argb);
    }

    private static Identifier getLineTex() {
        if (lineTex == null) {
            int w = 4, h = 16;
            BufferedImage bi = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
            for (int y = 0; y < h; y++) {
                float d = Math.abs((y + 0.5f) / (h * 0.5f) - 1.0f);
                float a = Math.max(0f, 1f - d * d);
                int ai = Math.round(a * 255f);
                int col = (ai << 24) | 0x00FFFFFF;
                for (int x = 0; x < w; x++) bi.setRGB(x, y, col);
            }
            lineTex = registerBuffered("line", bi);
        }
        return lineTex;
    }

    private static Identifier getThinRingTex() {
        if (thinRingTex == null) {
            int s = 128;
            BufferedImage bi = new BufferedImage(s, s, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = aa(bi);
            g.setColor(Color.WHITE);
            g.setStroke(new BasicStroke(6.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.drawOval(6, 6, s - 12, s - 12);
            g.dispose();
            thinRingTex = registerBuffered("thin_ring", bi);
        }
        return thinRingTex;
    }

    public static void drawThinRing(DrawContext ctx, float cx, float cy, float radius, int argb) {
        if (radius <= 0.5f || ((argb >>> 24) & 0xFF) == 0) return;
        int d = Math.max(4, Math.round(radius * 2f));
        ctx.drawTexture(RenderPipelines.GUI_TEXTURED, getThinRingTex(),
                Math.round(cx - radius), Math.round(cy - radius), 0f, 0f, d, d, d, d, argb);
    }

    /** Настоящая непрерывная сглаженная линия без точек и разрывов */
    public static void drawLine(DrawContext ctx, float x1, float y1, float x2, float y2, float thickness, int argb) {
        if (((argb >>> 24) & 0xFF) == 0) return;
        float dx = x2 - x1, dy = y2 - y1;
        float len = (float) Math.hypot(dx, dy);
        if (len < 0.35f) return;
        float angle = (float) Math.atan2(dy, dx);
        int drawLen = Math.max(1, Math.round(len + thickness * 0.45f));
        int drawTh = Math.max(1, Math.round(thickness));
        var m = ctx.getMatrices();
        m.pushMatrix();
        m.translate(x1, y1);
        m.rotate(angle);
        ctx.drawTexture(RenderPipelines.GUI_TEXTURED, getLineTex(),
                0, -drawTh / 2, 0f, 0f, drawLen, drawTh, drawLen, drawTh, argb);
        m.popMatrix();
    }

    /** Неоновая линия: мягкий внешний ореол + чёткое сплошное ядро */
    public static void drawGlowLine(DrawContext ctx, float x1, float y1, float x2, float y2, float coreWidth, int glowCol, int coreCol) {
        drawLine(ctx, x1, y1, x2, y2, Math.max(2.6f, coreWidth * 3.1f), glowCol);
        drawLine(ctx, x1, y1, x2, y2, Math.max(1.0f, coreWidth), coreCol);
    }

    public static void drawIcon(DrawContext ctx, String name, int x, int y, int size, int argb) {
        ctx.drawTexture(RenderPipelines.GUI_TEXTURED, getIconTex(name), x, y, 0f, 0f, size, size, size, size, argb);
    }

    public static void invalidateCustomCrosshair() {
        if (customCrosshairTex != null) {
            destroyQuietly(customCrosshairTex);
            customCrosshairTex = null;
        }
        if (customCrosshairShadowTex != null) {
            destroyQuietly(customCrosshairShadowTex);
            customCrosshairShadowTex = null;
        }
    }

    public static void drawCustomCrosshair(DrawContext ctx, boolean[][] grid, int cx, int cy, int drawSize, int accent) {
        if (customCrosshairTex == null || customCrosshairShadowTex == null) {
            int res = 144; // 9 cells * 16px = crisp unified vector silhouette
            int pad = 16;
            int total = res + pad * 2;
            int cell = res / 9;

            java.awt.geom.Area merged = new java.awt.geom.Area();
            for (int r = 0; r < 9; r++) {
                for (int c = 0; c < 9; c++) {
                    if (grid[r][c]) {
                        int x = pad + c * cell;
                        int y = pad + r * cell;
                        merged.add(new java.awt.geom.Area(new java.awt.Rectangle(x, y, cell, cell)));
                    }
                }
            }

            // Мягкая внешняя тень вокруг всего объединённого силуэта (без внутренних швов!)
            BufferedImage shadowBi = new BufferedImage(total, total, BufferedImage.TYPE_INT_ARGB);
            Graphics2D sg = aa(shadowBi);
            sg.setColor(new Color(0, 0, 0, 210));
            sg.setStroke(new BasicStroke(7.0f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            sg.draw(merged);
            sg.fill(merged);
            sg.dispose();
            customCrosshairShadowTex = registerBuffered("ch_sh", shadowBi);

            // Чистый сплошной белый силуэт (окрашивается акцентом)
            BufferedImage fgBi = new BufferedImage(total, total, BufferedImage.TYPE_INT_ARGB);
            Graphics2D fg = aa(fgBi);
            fg.setColor(Color.WHITE);
            fg.fill(merged);
            fg.dispose();
            customCrosshairTex = registerBuffered("ch_fg", fgBi);
        }

        int fullDraw = Math.max(9, Math.round(drawSize * (176f / 144f)));
        int x = cx - fullDraw / 2;
        int y = cy - fullDraw / 2;
        ctx.drawTexture(RenderPipelines.GUI_TEXTURED, customCrosshairShadowTex, x, y, 0f, 0f, fullDraw, fullDraw, fullDraw, fullDraw, 0xAA000000);
        ctx.drawTexture(RenderPipelines.GUI_TEXTURED, customCrosshairTex, x, y, 0f, 0f, fullDraw, fullDraw, fullDraw, fullDraw, accent);
    }

    public static void drawText(DrawContext ctx, String text, float x, float y, float size, boolean bold, int argb) {
        if (text == null || text.isEmpty() || ((argb >>> 24) & 0xFF) == 0) return;
        CachedText ct = getOrCreateText(text, size, bold);
        int drawW = Math.max(1, Math.round(ct.texW / (float) TEXT_SCALE));
        int drawH = Math.max(1, Math.round(ct.texH / (float) TEXT_SCALE));
        ctx.drawTexture(RenderPipelines.GUI_TEXTURED, ct.id,
                Math.round(x), Math.round(y), 0f, 0f, drawW, drawH, drawW, drawH, argb);
    }

    public static void drawCenteredText(DrawContext ctx, String text, float cx, float y, float size, boolean bold, int argb) {
        drawText(ctx, text, cx - getTextWidth(text, size, bold) * 0.5f, y, size, bold, argb);
    }

    public static float getTextWidth(String text, float size, boolean bold) {
        if (text == null || text.isEmpty()) return 0f;
        return getOrCreateText(text, size, bold).logicalW;
    }

    private static CachedText getOrCreateText(String text, float size, boolean bold) {
        int qSize = Math.round(size * 2f);
        String key = (bold ? "B|" : "R|") + qSize + "|" + text;
        CachedText existing = TEXT_CACHE.get(key);
        if (existing != null) return existing;

        Font font = new Font(FONT_NAME, bold ? Font.BOLD : Font.PLAIN, Math.round(size * TEXT_SCALE));
        BufferedImage probe = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
        Graphics2D pg = probe.createGraphics();
        pg.setFont(font);
        FontMetrics fm = pg.getFontMetrics();
        int pad = 8;
        int w = Math.max(4, fm.stringWidth(text) + pad * 2);
        int h = Math.max(4, fm.getAscent() + fm.getDescent() + pad);
        int baseline = fm.getAscent() + 2;
        pg.dispose();

        BufferedImage bi = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = bi.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
        g.setFont(font);
        g.setColor(Color.WHITE);
        g.drawString(text, pad, baseline);
        g.dispose();

        Identifier id = registerBuffered("txt", bi);
        CachedText ct = new CachedText(id, w, h, (w - pad * 2) / (float) TEXT_SCALE);
        TEXT_CACHE.put(key, ct);
        return ct;
    }

    private record CachedText(Identifier id, int texW, int texH, float logicalW) {}
}
