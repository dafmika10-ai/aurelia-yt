package dev.aurelia.music.gui;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;

import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

/**
 * Liquid glass tanpa shader: tiap bentuk dirender sekali ke tekstur seukuran piksel layar
 * (anti-aliasing analitik), lalu digambar 1:1. Koordinat memakai kanvas virtual.
 */
final class Draw {
    static final int TITLE = 0, ARTIST = 1, BODY = 2, SMALL = 3;
    private static final Style[] FONTS = {style("title"), style("artist"), style("body"), style("small")};

    private record Tex(Identifier id, int w, int h) {}
    private static final Map<String, Tex> cache = new HashMap<>();
    private static int counter;
    /** Piksel fisik per satuan virtual. */
    private static float density = 2;

    private interface Shader { int argb(int x, int y); }

    private static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath("aurelia-music", path);
    }

    private static Style style(String name) {
        return Style.EMPTY.withFont(new FontDescription.Resource(id(name)));
    }

    static void reset(float newDensity) {
        clear();
        density = Math.max(0.25f, newDensity);
    }

    static void density(float newDensity) {
        density = Math.max(0.25f, newDensity);
    }

    /** Panggil di awal frame agar cache tekstur tidak terus membesar. */
    static void trim() {
        if (cache.size() > 200) clear();
    }

    static void clear() {
        cache.values().forEach(t -> Minecraft.getInstance().getTextureManager().release(t.id()));
        cache.clear();
    }

    private static int px(int virtual) {
        return Math.max(1, Math.round(virtual * density));
    }

    private static Tex texture(String key, int w, int h, Shader shader) {
        Tex t = cache.get(key);
        if (t != null) return t;
        NativeImage image = new NativeImage(w, h, false);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) image.setPixel(x, y, shader.argb(x, y));
        }
        t = new Tex(id("gen/" + counter++), w, h);
        Minecraft.getInstance().getTextureManager().register(t.id(), new DynamicTexture(() -> "aurelia-ui", image));
        cache.put(key, t);
        return t;
    }

    private static void blit(GuiGraphics g, Tex t, int x, int y, int w, int h, int color) {
        g.blit(RenderPipelines.GUI_TEXTURED, t.id(), x, y, 0f, 0f, w, h, t.w(), t.h(), t.w(), t.h(), color);
    }

    /** Jarak bertanda ke tepi persegi membulat (negatif = di dalam). */
    private static float sdf(float x, float y, int w, int h, float r) {
        float qx = Math.abs(x - w / 2f) - (w / 2f - r);
        float qy = Math.abs(y - h / 2f) - (h / 2f - r);
        float ox = Math.max(qx, 0), oy = Math.max(qy, 0);
        return (float) Math.sqrt(ox * ox + oy * oy) + Math.min(Math.max(qx, qy), 0) - r;
    }

    private static float clamp(float v) {
        return v < 0 ? 0 : Math.min(v, 1);
    }

    static int lerp(int a, int b, float t) {
        int out = 0;
        for (int s = 0; s <= 24; s += 8) {
            int from = (a >>> s) & 255, to = (b >>> s) & 255;
            out |= Math.round(from + (to - from) * t) << s;
        }
        return out;
    }

    private static int over(int top, int bottom) {
        float ta = (top >>> 24) / 255f, ba = (bottom >>> 24) / 255f;
        float a = ta + ba * (1 - ta);
        if (a <= 0) return 0;
        int out = Math.round(a * 255) << 24;
        for (int s = 0; s <= 16; s += 8) {
            float c = (((top >>> s) & 255) * ta + ((bottom >>> s) & 255) * ba * (1 - ta)) / a;
            out |= Math.round(c) << s;
        }
        return out;
    }

    private static int cover(int argb, float coverage) {
        return (Math.round((argb >>> 24) * coverage) << 24) | (argb & 0xFFFFFF);
    }

    /** Persegi membulat halus dengan gradien vertikal. */
    static void round(GuiGraphics g, int x, int y, int w, int h, int r, int top, int bottom) {
        glass(g, x, y, w, h, r, top, bottom, 0, 0);
    }

    /** Panel kaca: isi bergradien + garis 1px putih, terang di kiri atas, redup di kanan bawah. */
    static void glass(GuiGraphics g, int x, int y, int w, int h, int r, int top, int bottom,
                      int lightAlpha, int darkAlpha) {
        int pw = px(w), ph = px(h);
        float pr = Math.min(r * density, Math.min(pw, ph) / 2f);
        float line = Math.max(1, density * 0.8f);
        String key = "g" + pw + "," + ph + "," + pr + "," + top + "," + bottom + "," + lightAlpha + "," + darkAlpha;
        Tex t = texture(key, pw, ph, (ix, iy) -> {
            float d = sdf(ix + 0.5f, iy + 0.5f, pw, ph, pr);
            float inside = clamp(0.5f - d);
            if (inside <= 0) return 0;
            float fx = ix / (float) pw, fy = iy / (float) ph;
            int color = lerp(top, bottom, fy);
            if (lightAlpha > 0) {
                int sheen = Math.round(22 * clamp(1 - (fx + fy * 2.5f)));
                color = over((sheen << 24) | 0xFFFFFF, color);
                float rim = clamp(d + line + 0.5f);
                int alpha = Math.round(lightAlpha + (darkAlpha - lightAlpha) * clamp((fx + fy) / 2));
                color = over((Math.round(alpha * rim) << 24) | 0xFFFFFF, color);
            }
            return cover(color, inside);
        });
        blit(g, t, x, y, w, h, -1);
    }

    static void circle(GuiGraphics g, int cx, int cy, int r, int color) {
        round(g, cx - r, cy - r, r * 2, r * 2, r, color, color);
    }

    /** Cahaya radial lembut. */
    static void glow(GuiGraphics g, int cx, int cy, int r, int color) {
        Tex t = texture("glow", 256, 256, (x, y) -> {
            float dx = (x - 127.5f) / 128, dy = (y - 127.5f) / 128;
            float a = clamp(1 - (float) Math.sqrt(dx * dx + dy * dy));
            return (Math.round(a * a * 255) << 24) | 0xFFFFFF;
        });
        blit(g, t, cx - r, cy - r, r * 2, r * 2, color);
    }

    /** Ikon PNG 128px, di-resample ke ukuran layar agar tetap halus, lalu diwarnai. */
    static void icon(GuiGraphics g, String name, int cx, int cy, int size, int color) {
        int s = px(size);
        String key = "i" + name + s;
        if (!cache.containsKey(key)) {
            try (InputStream in = Minecraft.getInstance().getResourceManager()
                    .open(id("textures/icon/" + name + ".png"));
                 NativeImage src = NativeImage.read(in)) {
                float step = src.getWidth() / (float) s;
                texture(key, s, s, (x, y) -> {
                    int alpha = 0;
                    for (int j = 0; j < 4; j++) {
                        for (int i = 0; i < 4; i++) {
                            int sx = Math.min(src.getWidth() - 1, (int) ((x + (i + 0.5f) / 4) * step));
                            int sy = Math.min(src.getHeight() - 1, (int) ((y + (j + 0.5f) / 4) * step));
                            alpha += src.getPixel(sx, sy) >>> 24;
                        }
                    }
                    int pixel = src.getPixel(Math.min(src.getWidth() - 1, (int) ((x + 0.5f) * step)),
                            Math.min(src.getHeight() - 1, (int) ((y + 0.5f) * step)));
                    int rgb = name.equals("check") ? pixel & 0xFFFFFF : 0xFFFFFF;
                    return ((alpha / 16) << 24) | rgb;
                });
            } catch (Exception e) {
                System.err.println("[AURELIA] ikon " + name + ": " + e.getMessage());
                return;
            }
        }
        blit(g, cache.get(key), cx - size / 2, cy - size / 2, size, size, color);
    }

    private static int sample(int[] img, int size, float u, float v) {
        int x0 = (int) Math.max(0, Math.min(size - 1, u)), y0 = (int) Math.max(0, Math.min(size - 1, v));
        int x1 = Math.min(size - 1, x0 + 1), y1 = Math.min(size - 1, y0 + 1);
        float fx = clamp(u - x0), fy = clamp(v - y0);
        return lerp(lerp(img[y0 * size + x0], img[y0 * size + x1], fx),
                lerp(img[y1 * size + x0], img[y1 * size + x1], fx), fy);
    }

    /** Cover (persegi) dipotong tengah mengisi panel, sudut membulat. */
    static void art(GuiGraphics g, String trackId, int[] img, int size, int x, int y, int w, int h, int r) {
        int pw = px(w), ph = px(h);
        float pr = r * density, scale = Math.max(pw, ph) / (float) size;
        Tex t = texture("a" + trackId + pw + "x" + ph, pw, ph, (ix, iy) -> {
            float u = (ix - pw / 2f) / scale + size / 2f, v = (iy - ph / 2f) / scale + size / 2f;
            return cover(sample(img, size, u, v) | 0xFF000000, clamp(0.5f - sdf(ix + 0.5f, iy + 0.5f, pw, ph, pr)));
        });
        blit(g, t, x, y, w, h, -1);
    }

    /** Blur ekstrem: cover diringkas jadi 5x5 warna, diinterpolasi halus dan digelapkan. */
    static void backdrop(GuiGraphics g, String key, int[] colors, int x, int y, int w, int h) {
        Tex t = texture("bg" + key, 320, 180, (ix, iy) -> {
            float u = ix / 319f * 4, v = iy / 179f * 4;
            int iu = Math.min(3, (int) u), iv = Math.min(3, (int) v);
            float fu = u - iu, fv = v - iv;
            fu = fu * fu * (3 - 2 * fu);
            fv = fv * fv * (3 - 2 * fv);
            int c = lerp(lerp(colors[iv * 5 + iu], colors[iv * 5 + iu + 1], fu),
                    lerp(colors[iv * 5 + iu + 5], colors[iv * 5 + iu + 6], fu), fv);
            float dx = ix / 320f - 0.5f, dy = iy / 180f - 0.5f;
            return lerp(c | 0xFF000000, 0xFF06070D, clamp(0.38f + (dx * dx + dy * dy) * 0.9f));
        });
        blit(g, t, x, y, w, h, -1);
    }

    private static Component component(String s, int role) {
        return Component.literal(s).setStyle(FONTS[role]);
    }

    static int width(Font font, String s, int role) {
        return font.width(component(s, role));
    }

    /** y = garis dasar (baseline) teks. */
    static void text(GuiGraphics g, Font font, String s, int x, int baseline, int role, int color) {
        g.drawString(font, component(s, role), x, baseline - 7, color, false);
    }

    static void centered(GuiGraphics g, Font font, String s, int cx, int baseline, int role, int color) {
        text(g, font, s, cx - width(font, s, role) / 2, baseline, role, color);
    }

    static void spaced(GuiGraphics g, Font font, String s, int x, int baseline, int role, int color, float gap) {
        float at = x;
        for (int i = 0; i < s.length(); i++) {
            String c = s.substring(i, i + 1);
            text(g, font, c, Math.round(at), baseline, role, color);
            at += width(font, c, role) + gap;
        }
    }

    static String fit(Font font, String s, int role, int max) {
        if (width(font, s, role) <= max) return s;
        int end = s.length();
        while (end > 0 && width(font, s.substring(0, end) + "…", role) > max) end--;
        return s.substring(0, end) + "…";
    }
}
