package dev.aurelia.music;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Saat aktif: nama akun, teks pencarian, dan pesan chat mod disembunyikan. */
public final class StreamMode {
    private static volatile boolean active;
    private static Path flag;

    public static void load(Path file) {
        flag = file;
        active = Files.exists(file);
    }

    public static boolean active() {
        return active;
    }

    public static void toggle() {
        active = !active;
        try {
            if (active) {
                Files.createDirectories(flag.getParent());
                if (!Files.exists(flag)) Files.createFile(flag);
            } else {
                Files.deleteIfExists(flag);
            }
        } catch (IOException e) {
            System.err.println("[AURELIA] stream mode tidak tersimpan: " + e.getMessage());
        }
    }
}
