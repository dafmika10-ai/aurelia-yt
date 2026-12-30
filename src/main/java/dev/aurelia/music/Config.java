package dev.aurelia.music;

import dev.aurelia.music.audio.AudioSink;
import dev.aurelia.music.audio.JavaSoundSink;
import dev.aurelia.music.audio.OpenAlSink;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/** config/aurelia/config.properties; bisa diubah dari menu atau /am. */
public final class Config {
    public volatile String url = "http://127.0.0.1:8765";
    public volatile String token = "";
    public volatile String audio = "auto"; // auto | javasound | openal
    public volatile boolean hud = true;
    public volatile int hudX = 0, hudY = 6, hudScale = 80, uiScale = 80;
    private final Path file;

    private Config(Path file) {
        this.file = file;
    }

    public static Config load(Path file) {
        Config c = new Config(file);
        Properties p = new Properties();
        if (Files.exists(file)) {
            try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                p.load(r);
            } catch (IOException | IllegalArgumentException e) {
                System.err.println("[AURELIA] config tidak terbaca: " + e.getMessage());
            }
        }
        c.url = p.getProperty("url", c.url).strip();
        c.token = p.getProperty("token", c.token).strip();
        c.audio = p.getProperty("audio", c.audio).strip().toLowerCase();
        c.hud = !p.getProperty("hud", "true").strip().equalsIgnoreCase("false");
        c.hudX = number(p, "hud_x", c.hudX);
        c.hudY = number(p, "hud_y", c.hudY);
        c.hudScale = number(p, "hud_scale", c.hudScale);
        c.uiScale = number(p, "ui_scale", c.uiScale);
        c.save();
        return c;
    }

    private static int number(Properties p, String key, int fallback) {
        try {
            return Integer.parseInt(p.getProperty(key, "").strip());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    public synchronized void save() {
        uiScale = Math.max(50, Math.min(100, uiScale));
        hudScale = Math.max(40, Math.min(200, hudScale));
        hudX = Math.max(-600, Math.min(600, hudX));
        hudY = Math.max(0, Math.min(400, hudY));
        Properties p = new Properties();
        p.setProperty("url", url);
        p.setProperty("token", token);
        p.setProperty("audio", audio);
        p.setProperty("hud", Boolean.toString(hud));
        p.setProperty("hud_x", Integer.toString(hudX));
        p.setProperty("hud_y", Integer.toString(hudY));
        p.setProperty("hud_scale", Integer.toString(hudScale));
        p.setProperty("ui_scale", Integer.toString(uiScale));
        try {
            Files.createDirectories(file.getParent());
            try (Writer w = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
                p.store(w, "AURELIA Music. url = alamat aurelia_service.py yang SEDANG BERJALAN"
                        + " (wajib untuk YouTube Music). Ubah di game: Setelan, atau /am server; lalu /am reload");
            }
        } catch (IOException e) {
            System.err.println("[AURELIA] config tidak tersimpan: " + e.getMessage());
        }
    }

    public void cycleAudio() {
        audio = audio.equals("auto") ? "openal" : audio.equals("openal") ? "javasound" : "auto";
        save();
    }

    /** Dibaca setiap lagu baru; mode auto jatuh ke OpenAL jika Java Sound gagal. */
    public AudioSink openSink() throws Exception {
        boolean android = System.getenv("ANDROID_ROOT") != null || Files.exists(Path.of("/system/build.prop"));
        if (audio.equals("openal") || (audio.equals("auto") && android)) return new OpenAlSink();
        if (audio.equals("javasound")) return new JavaSoundSink();
        try {
            return new JavaSoundSink();
        } catch (Exception e) {
            return new OpenAlSink();
        }
    }
}
