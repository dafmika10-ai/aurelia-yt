package dev.aurelia.music.command;

import dev.aurelia.music.audio.AudioManager;
import dev.aurelia.music.audio.MusicService;

import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Pintu masuk !play / !req dari chat, bot, atau webhook (mis. TikTok Live).
 * Adapter eksternal cukup memanggil handle(user, pesan).
 */
public final class RequestHandler {
    private static final long COOLDOWN_MS = 15_000;

    private final MusicService service;
    private final AudioManager audio;
    private final Consumer<String> status;
    private final Map<String, Long> lastRequest = new ConcurrentHashMap<>();

    public RequestHandler(MusicService service, AudioManager audio, Consumer<String> status) {
        this.service = service;
        this.audio = audio;
        this.status = status;
    }

    public boolean handle(String user, String message) {
        String[] parts = message.strip().split("\\s+", 2);
        String cmd = parts[0].toLowerCase(Locale.ROOT);
        if (parts.length < 2 || !(cmd.equals("!play") || cmd.equals("!req"))) return false;
        if (parts[1].length() > 200) return false;

        long now = System.currentTimeMillis();
        Long last = lastRequest.get(user);
        if (last != null && now - last < COOLDOWN_MS) return false;
        lastRequest.put(user, now);

        request(user, parts[1]);
        return true;
    }

    public void request(String user, String query) {
        service.search(query, 1).whenComplete((tracks, error) -> {
            if (error != null || tracks.isEmpty()) {
                Throwable cause = error == null ? null : error.getCause() != null ? error.getCause() : error;
                status.accept(cause == null ? "Tidak ketemu: " + query : cause.getMessage());
                return;
            }
            var track = tracks.get(0).requestedBy(user);
            status.accept(audio.enqueue(track) ? "+ " + track.title() : "Antrean penuh");
        });
    }
}
