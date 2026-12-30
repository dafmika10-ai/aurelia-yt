package dev.aurelia.music.gui;

import com.mojang.blaze3d.platform.NativeImage;
import dev.aurelia.music.AureliaClient;
import net.minecraft.client.Minecraft;

import java.util.HashMap;
import java.util.Map;

/** Piksel cover + palet ambient; diakses hanya dari render thread. */
final class Covers {
    record Art(int[] pixels, int size, int[] palette) {}

    private static final Map<String, Art> cache = new HashMap<>();

    /** null = belum ada, pakai placeholder. */
    static Art get(String id) {
        if (!cache.containsKey(id)) {
            if (cache.size() > 24) cache.clear();
            cache.put(id, null);
            AureliaClient.service.cover(id).thenAccept(bytes -> Minecraft.getInstance().execute(() -> {
                try (NativeImage image = NativeImage.read(bytes)) {
                    cache.put(id, read(image));
                } catch (Exception e) {
                    System.err.println("[AURELIA] cover gagal: " + e.getMessage());
                }
            }));
        }
        return cache.get(id);
    }

    private static Art read(NativeImage image) {
        int size = Math.min(image.getWidth(), image.getHeight());
        int[] px = new int[size * size];
        long[][] sum = new long[25][4];
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                int c = image.getPixel(x, y);
                px[y * size + x] = c;
                long[] cell = sum[y * 5 / size * 5 + x * 5 / size];
                cell[0] += (c >> 16) & 255;
                cell[1] += (c >> 8) & 255;
                cell[2] += c & 255;
                cell[3]++;
            }
        }
        int[] palette = new int[25];
        for (int i = 0; i < 25; i++) {
            long n = Math.max(1, sum[i][3]);
            palette[i] = 0xFF000000 | (int) (sum[i][0] / n) << 16 | (int) (sum[i][1] / n) << 8 | (int) (sum[i][2] / n);
        }
        return new Art(px, size, palette);
    }
}
