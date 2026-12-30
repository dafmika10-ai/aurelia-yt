package dev.aurelia.music.audio;

public record Track(String id, String title, String artist, int durationSec, String requester) {
    public String url() {
        return "https://www.youtube.com/watch?v=" + id;
    }

    public Track requestedBy(String who) {
        return new Track(id, title, artist, durationSec, who);
    }
}
