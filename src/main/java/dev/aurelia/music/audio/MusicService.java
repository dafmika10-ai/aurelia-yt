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

/** Klien service pendamping. Tidak pernah memblokir thread render. */
public final class MusicService {
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final String base;
    private final String token;

    public MusicService(String base, String token) {
        this.base = base.replaceAll("/+$", "");
        this.token = token;
    }

    public CompletableFuture<List<Track>> search(String query, int limit) {
        String path = "/search?limit=" + limit + "&q=" + URLEncoder.encode(query, StandardCharsets.UTF_8);
        return json(path).thenApply(root -> {
            List<Track> out = new ArrayList<>();
            for (JsonElement e : root.getAsJsonArray()) {
                JsonObject o = e.getAsJsonObject();
                out.add(new Track(o.get("id").getAsString(), o.get("title").getAsString(),
                        o.get("artist").getAsString(), o.get("duration").getAsInt(), ""));
            }
            return out;
        });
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
        var response = http.send(request("/stream/" + track.id() + "?from=" + fromSec, 60),
                HttpResponse.BodyHandlers.ofInputStream());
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
                    if (t != null) throw new CompletionException(new IOException("Service AURELIA tidak terjangkau"));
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
