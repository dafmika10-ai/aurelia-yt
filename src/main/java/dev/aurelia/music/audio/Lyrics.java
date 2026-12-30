package dev.aurelia.music.audio;

import java.util.List;

public record Lyrics(boolean synced, List<Line> lines) {
    public record Line(long ms, String text) {}

    public static final Lyrics NONE = new Lyrics(false, List.of());

    /** Baris aktif; kosong jika lirik tidak tersinkron. */
    public String at(double seconds) {
        String current = "";
        if (!synced) return current;
        for (Line l : lines) {
            if (l.ms() > seconds * 1000) break;
            current = l.text();
        }
        return current;
    }
}
