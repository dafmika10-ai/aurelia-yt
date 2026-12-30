package dev.aurelia.music.audio;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/**
 * Klien service pendamping. Mod TIDAK bisa mencari atau memutar YouTube Music sendiri:
 * service/aurelia_service.py (atau server remote yang menjalankannya) wajib aktif.
 * 127.0.0.1 berarti "perangkat ini"; untuk server lain ganti URL di Setelan atau /am server.
 */
public final class MusicService {
    public static final String DEFAULT_URL = "http://127.0.0.1:8765";

    // HTTP/1.1: service tidak mendukung upgrade h2c
    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(5)).build();
    private volatile String base = DEFAULT_URL;
    private volatile String token = "";

    public MusicService(String url, String token) {
        setUrl(url);
        setToken(token);
    }

    /** @return false jika URL tidak valid (nilai lama dipertahankan). */
    public boolean setUrl(String url) {
        if (url == null) return false;
        try {
            String u = url.strip().replaceAll("/+$", "");
            if (u.isEmpty()) return false;
            if (!u.contains("://")) u = "http://" + u;
            u = u.replace("//0.0.0.0", "//127.0.0.1"); // alamat bind bukan alamat tujuan
            URI uri = URI.create(u);
            String scheme = uri.getScheme();
            if (uri.getHost() == null || scheme == null || !scheme.matches("(?i)https?")) return false;
            base = u;
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    public boolean setToken(String value) {
        if (!value.matches("[\\x21-\\x7e]*")) return false;
        token = value;
        return true;
    }

    public String url() { return base; }

    private String unreachable() {
        String where = dev.aurelia.music.StreamMode.active() ? "(disembunyikan)" : base;
        boolean local = base.contains("//127.0.0.1") || base.contains("//localhost");
        return "Service tidak aktif di " + where + (local
                ? ". Jalankan aurelia_service.py di perangkat ini atau ganti URL."
                : ". Cek service, jaringan, dan URL.");
    }

    /** Teks status koneksi untuk menu dan /am status. */
    public CompletableFuture<String> health() {
        return json("/health").thenApply(root -> root.getAsJsonObject().get("ai").getAsBoolean()
                ? "Tersambung (Luxy AI aktif)" : "Tersambung (Luxy AI tanpa API key)");
    }

    public static String reason(Throwable t) {
        if (t.getCause() != null) t = t.getCause();
        return t.getMessage() == null ? "Gagal menghubungi service" : t.getMessage();
    }

    public CompletableFuture<List<Track>> search(String query, int limit) {
        String cleanQuery = query == null ? "" : query.strip();
        if (cleanQuery.length() > 500) cleanQuery = cleanQuery.substring(0, 500);
        int safeLimit = Math.max(1, Math.min(limit, 50));
        String path = "/search?limit=" + safeLimit + "&q="
                + URLEncoder.encode(cleanQuery, StandardCharsets.UTF_8);

        return json(path).thenApply(root -> {
            List<Track> out = new ArrayList<>();
            if (root == null || !root.isJsonArray()) return out;

            for (JsonElement e : root.getAsJsonArray()) {
                if (e == null || !e.isJsonObject()) continue;
                JsonObject o = e.getAsJsonObject();
                String id = getStringSafe(o, "id", "");
                String title = getStringSafe(o, "title", "Tanpa Judul");
                String artist = getStringSafe(o, "artist", "Artis Tidak Diketahui");
                int duration = Math.max(0, getIntSafe(o, "duration", 0));
                // Track's fifth field is requester, not cover URL; keep it empty for search results.
                if (!id.isEmpty()) out.add(new Track(id, title, artist, duration, ""));
            }
            return out;
        });
    }

    private static String getStringSafe(JsonObject o, String key, String fallback) {
        if (o == null || !o.has(key) || o.get(key).isJsonNull()) return fallback;
        try {
            return o.get(key).getAsString();
        } catch (RuntimeException ignored) {
            return fallback;
        }
    }

    private static int getIntSafe(JsonObject o, String key, int fallback) {
        if (o == null || !o.has(key) || o.get(key).isJsonNull()) return fallback;
        try {
            return o.get(key).getAsInt();
        } catch (RuntimeException ignored) {
            return fallback;
        }
    }

    public CompletableFuture<Lyrics> lyrics(Track track) {
        return json("/lyrics/" + track.id()).thenApply(root -> {
            JsonObject o = root.getAsJsonObject();
            List<Lyrics.Line> lines = new ArrayList<>();
            for (JsonElement e : o.getAsJsonArray("lines")) {
                JsonObject l = e.getAsJsonObject();
                lines.add(new Lyrics.Line(l.get("ms").getAsLong(), l.get("text").getAsString()));
            }
            return new Lyrics(o.get("synced").getAsBoolean(), List.copyOf(lines));
        });
    }

    public CompletableFuture<byte[]> cover(String id) {
        return http.sendAsync(request("/cover/" + id, 30), HttpResponse.BodyHandlers.ofByteArray())
                .thenApply(r -> {
                    if (r.statusCode() != 200) throw new CompletionException(new IOException("Cover tidak ada"));
                    return r.body();
                });
    }

    public CompletableFuture<String> ask(String question, String context) {
        JsonObject body = new JsonObject();
        body.addProperty("question", question);
        body.addProperty("context", context);
        var b = HttpRequest.newBuilder(URI.create(base + "/ask")).timeout(Duration.ofSeconds(45))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8));
        if (!token.isEmpty()) b.header("X-Aurelia-Token", token);
        return http.sendAsync(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)).thenApply(r -> {
            if (r.statusCode() != 200) throw new CompletionException(new IOException(error(r.body())));
            return JsonParser.parseString(r.body()).getAsJsonObject().get("answer").getAsString();
        });
    }

    /** Blocking: hanya dipanggil dari thread audio. */
    InputStream stream(Track track, int fromSec) throws IOException, InterruptedException {
        HttpResponse<InputStream> response;
        try {
            response = http.send(request("/stream/" + track.id() + "?from=" + fromSec, 90),
                    HttpResponse.BodyHandlers.ofInputStream());
        } catch (IOException e) {
            throw new IOException(unreachable(), e);
        }
        if (response.statusCode() != 200) {
            try (InputStream body = response.body()) {
                throw new IOException(error(new String(body.readAllBytes(), StandardCharsets.UTF_8)));
            }
        }
        return response.body();
    }

    private CompletableFuture<JsonElement> json(String path) {
        return http.sendAsync(request(path, 30), HttpResponse.BodyHandlers.ofString())
                .handle((r, t) -> {
                    if (t != null) throw new CompletionException(new IOException(unreachable()));
                    if (r.statusCode() != 200) throw new CompletionException(new IOException(error(r.body())));
                    return JsonParser.parseString(r.body());
                });
    }

    private HttpRequest request(String path, int timeoutSec) {
        var b = HttpRequest.newBuilder(URI.create(base + path)).timeout(Duration.ofSeconds(timeoutSec));
        if (!token.isEmpty()) b.header("X-Aurelia-Token", token);
        return b.build();
    }

    private static String error(String body) {
        try {
            return JsonParser.parseString(body).getAsJsonObject().get("error").getAsString();
        } catch (RuntimeException e) {
            return "Service error";
        }
    }
}
