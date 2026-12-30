package dev.aurelia.music.gui;

import dev.aurelia.music.AureliaClient;
import dev.aurelia.music.Config;
import dev.aurelia.music.audio.AudioManager;
import dev.aurelia.music.audio.Track;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.Identifier;

/** Kapsul liquid glass di tengah atas layar. */
public final class DynamicIslandHud {
    private static final int W = 360, H = 54;
    private static final int WHITE = 0xFFF6F7FA, MUTED = 0xB3E4E6F0, GREEN = 0xFF2EDB7C;

    public static void register() {
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("aurelia-music", "dynamic_island"),
                DynamicIslandHud::render);
    }

    private static void render(GuiGraphics g, DeltaTracker delta) {
        Minecraft mc = Minecraft.getInstance();
        Config config = AureliaClient.config;
        if (!config.hud || mc.options.hideGui || mc.screen instanceof AureliaScreen
                || mc.options.keyPlayerList.isDown() || mc.getDebugOverlay().showDebugScreen()) return;
        AudioManager.NowPlaying now = AureliaClient.audio.nowPlaying();
        if (now == null) return;

        float guiScale = (float) mc.getWindow().getGuiScale();
        // 2 piksel fisik per satuan (font tajam), maksimal 60% lebar layar
        float k = Math.min(2f / guiScale * config.hudScale / 100f, g.guiWidth() * 0.9f / W);
        Draw.trim();
        Draw.density(k * guiScale);

        g.pose().pushMatrix();
        // hud_x dan hud_y dalam satuan GUI; kapsul tidak keluar layar
        float x = Math.max(0, Math.min(g.guiWidth() - W * k, (g.guiWidth() - W * k) / 2f + config.hudX));
        g.pose().translate(x, (float) config.hudY);
        g.pose().scale(k, k);
        island(g, mc, now);
        g.pose().popMatrix();
    }

    private static void island(GuiGraphics g, Minecraft mc, AudioManager.NowPlaying now) {
        Track track = now.track();
        Draw.glass(g, 0, 0, W, H, H / 2, 0x8C171A2A, 0xA6090B12, 130, 24);

        Covers.Art art = Covers.get(track.id());
        if (art == null) {
            Draw.circle(g, 27, 27, 20, 0xFF2C3558);
            Draw.circle(g, 27, 27, 6, 0xFF7656C9);
        } else {
            Draw.art(g, track.id(), art.pixels(), art.size(), 7, 7, 40, 40, 20);
        }

        float level = AureliaClient.audio.level();
        long tick = System.currentTimeMillis() / 90;
        for (int i = 0; i < 4; i++) {
            int bar = 4 + (int) (Math.min(1, level * 1.4f) * ((tick + i * 3) % 7) * 2.5f);
            Draw.round(g, 314 + i * 7, 27 - bar / 2, 4, bar, 2, GREEN, GREEN);
        }

        String lyric = now.lyrics().at(now.position()).strip();
        boolean hasLyric = !lyric.isEmpty() && !lyric.equals("♪");
        String first = hasLyric ? lyric : track.title();
        String second = hasLyric ? track.title() + " • " + track.artist() : track.artist();
        if (now.paused()) second = "Dijeda • " + second;

        Draw.centered(g, mc.font, Draw.fit(mc.font, first, Draw.BODY, 244), 180, 23, Draw.BODY, WHITE);
        Draw.centered(g, mc.font, Draw.fit(mc.font, second, Draw.SMALL, 244), 180, 40, Draw.SMALL, MUTED);

        if (track.durationSec() > 0) {
            float progress = (float) Math.min(1, now.position() / track.durationSec());
            g.fill(58, 47, 302, 48, 0x30FFFFFF);
            g.fill(58, 47, 58 + (int) (244 * progress), 48, GREEN);
        }
    }
}
