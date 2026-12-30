package dev.aurelia.music;

import com.google.gson.Gson;
import dev.aurelia.music.audio.Track;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public final class LikedSongs {
    private final Path file;
    private final List<Track> songs = new ArrayList<>();

    public LikedSongs(Path file) {
        this.file = file;
        try {
            if (Files.exists(file)) {
                Track[] saved = new Gson().fromJson(Files.readString(file), Track[].class);
                if (saved != null) songs.addAll(Arrays.asList(saved));
            }
        } catch (IOException | RuntimeException e) {
            System.err.println("[AURELIA] liked.json tidak terbaca: " + e.getMessage());
        }
    }

    public List<Track> all() { return List.copyOf(songs); }

    public boolean contains(Track t) {
        return songs.stream().anyMatch(s -> s.id().equals(t.id()));
    }

    public void toggle(Track t) {
        if (!songs.removeIf(s -> s.id().equals(t.id()))) songs.add(0, t);
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, new Gson().toJson(songs));
        } catch (IOException e) {
            System.err.println("[AURELIA] gagal menyimpan liked.json: " + e.getMessage());
        }
    }
}
