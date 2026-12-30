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

/** config/aurelia/config.properties (dibaca saat game dibuka). */
public record Config(String url, String token, String audio, boolean hud, int hudY) {
    public static Config load(Path file) {
        Properties p = new Properties();
        p.setProperty("url", "http://127.0.0.1:8765");
        p.setProperty("token", "");
        p.setProperty("audio", "auto"); // auto | javasound | openal
        p.setProperty("hud", "true");
        p.setProperty("hud_y", "6"); // naikkan jika tertutup boss bar
        try {
            if (Files.exists(file)) {
                try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                    p.load(r);
                }
            } else {
                Files.createDirectories(file.getParent());
                try (Writer w = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
                    p.store(w, "AURELIA Music");
                }
            }
        } catch (IOException | IllegalArgumentException e) {
            System.err.println("[AURELIA] config tidak terbaca: " + e.getMessage());
        }
        return new Config(p.getProperty("url").strip(), p.getProperty("token").strip(),
                p.getProperty("audio").strip().toLowerCase(),
                !p.getProperty("hud").strip().equalsIgnoreCase("false"), number(p.getProperty("hud_y"), 6));
    }

    private static int number(String value, int fallback) {
        try {
            return Integer.parseInt(value.strip());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    public AudioSink.Factory sinkFactory() {
        boolean openal = audio.equals("openal")
                || (audio.equals("auto") && System.getenv("ANDROID_ROOT") != null);
        return openal ? OpenAlSink::new : JavaSoundSink::new;
    }
}
