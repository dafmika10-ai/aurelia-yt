package dev.aurelia.music.audio;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;

/** Streaming: service pendamping (PCM via HTTP) -> AudioSink. */
public final class AudioManager {
    public enum Loop { OFF, ONE, ALL }

    private static final int RATE = 48000, FRAME = 4, MAX_QUEUE = 100, MAX_HISTORY = 50;

    public record NowPlaying(Track track, double position, boolean paused, Lyrics lyrics) {}

    private final MusicService service;
    private final AudioSink.Factory sinks;
    private final Consumer<String> status;
    private final Deque<Track> queue = new ArrayDeque<>();
    private final Deque<Track> history = new ArrayDeque<>();

    private Session session;
    private volatile boolean shuffle;
    private volatile boolean paused;
    private volatile int volume = 60;
    private volatile Loop loop = Loop.OFF;
    private volatile float level; // 0..1, untuk visualizer

    public AudioManager(MusicService service, AudioSink.Factory sinks, Consumer<String> status) {
        this.sinks = sinks;
        this.service = service;
        this.status = status;
    }

    public synchronized boolean enqueue(Track t) {
        if (queue.size() >= MAX_QUEUE) return false;
        queue.add(t);
        if (session == null) advance();
        return true;
    }

    public synchronized void skip() {
        leaveCurrent(true);
        advance();
    }

    public synchronized void playNow(Track t) {
        leaveCurrent(false);
        paused = false;
        start(t, 0);
    }

    /** Lewat 3 detik: ulang dari awal; selain itu ke lagu sebelumnya. */
    public synchronized void previous() {
        if (session == null && history.isEmpty()) return;
        if (session != null && (session.position() > 3 || history.isEmpty())) {
            seekTo(0);
            return;
        }
        Track last = history.pollFirst();
        if (session != null) {
            session.cancel();
            queue.addFirst(session.track);
        }
        paused = false;
        start(last, 0);
    }

    public synchronized void seekTo(double seconds) {
        if (session != null) seek((int) Math.round(seconds - session.position()));
    }

    public void toggleShuffle() { shuffle = !shuffle; }
    public boolean shuffle() { return shuffle; }
    public Loop loop() { return loop; }

    public synchronized void stop() {
        queue.clear();
        leaveCurrent(false);
    }

    public synchronized void togglePause() {
        paused = !paused;
    }

    /** Geser relatif, mis. -10 / +10 detik. */
    public synchronized void seek(int deltaSec) {
        if (session == null) return;
        Session old = session;
        double target = Math.max(0, old.position() + deltaSec);
        if (old.track.durationSec() > 0) target = Math.min(target, old.track.durationSec() - 1);
        old.cancel();
        start(old.track, (int) Math.max(0, target));
    }

    public void setVolume(int v) { volume = Math.max(0, Math.min(100, v)); }
    public int volume() { return volume; }
    public Loop cycleLoop() { return loop = Loop.values()[(loop.ordinal() + 1) % 3]; }
    public boolean paused() { return paused; }
    public float level() { return paused ? 0 : level; }
    public synchronized Track current() { return session == null ? null : session.track; }
    public synchronized double position() { return session == null ? 0 : session.position(); }
    public synchronized List<Track> queue() { return new ArrayList<>(queue); }
    public synchronized List<Track> history() { return new ArrayList<>(history); }

    /** Snapshot metadata untuk HUD/GUI; aman dipanggil tiap frame. */
    public synchronized NowPlaying nowPlaying() {
        if (session == null) return null;
        return new NowPlaying(session.track, session.position(), paused, session.lyrics);
    }

    private void leaveCurrent(boolean requeueIfLoopAll) {
        if (session == null) return;
        session.cancel();
        history.addFirst(session.track);
        while (history.size() > MAX_HISTORY) history.removeLast();
        if (requeueIfLoopAll && loop == Loop.ALL) queue.add(session.track);
        session = null;
    }

    private void advance() {
        paused = false;
        Track next = null;
        int skip = shuffle && !queue.isEmpty() ? ThreadLocalRandom.current().nextInt(queue.size()) : 0;
        for (var it = queue.iterator(); it.hasNext(); skip--) {
            Track t = it.next();
            if (skip == 0) {
                next = t;
                it.remove();
                break;
            }
        }
        if (next != null) start(next, 0);
    }

    private void start(Track track, int from) {
        Session s = new Session(track, from);
        session = s;
        service.lyrics(track).thenAccept(l -> s.lyrics = l); // gagal = tetap tanpa lirik
        s.setDaemon(true);
        s.start();
    }

    private synchronized void finished(Session s, boolean ok) {
        if (s != session) return; // sudah diganti skip/seek/stop
        if (ok && loop == Loop.ONE) {
            start(s.track, 0);
            return;
        }
        leaveCurrent(ok); // lagu gagal tidak dimasukkan lagi
        advance();
    }

    private final class Session extends Thread {
        final Track track;
        final int from;
        volatile Lyrics lyrics = Lyrics.NONE;
        private volatile AudioSink sink;
        private volatile double played;
        volatile boolean cancelled;
        private volatile InputStream input;

        Session(Track track, int from) {
            super("aurelia-audio");
            this.track = track;
            this.from = from;
        }

        double position() {
            return from + played;
        }

        void cancel() {
            cancelled = true;
            close(input);
            AudioSink out = sink;
            if (out != null) out.abort();
        }

        private void close(InputStream in) {
            if (in == null) return;
            try {
                in.close();
            } catch (IOException ignored) {
            }
        }

        @Override
        public void run() {
            boolean ok = false;
            try {
                input = service.stream(track, from);
                if (cancelled) return;
                ok = pump(input);
                if (!ok && !cancelled) status.accept("Gagal memutar: " + track.title());
            } catch (Exception e) {
                if (!cancelled) status.accept(track.title() + ": " + e.getMessage());
            } finally {
                close(input);
                level = 0;
                if (!cancelled) finished(this, ok);
            }
        }

        private boolean pump(InputStream in) throws Exception {
            try (AudioSink out = sinks.open()) {
                sink = out;
                byte[] buf = new byte[4096];
                boolean got = false;
                int n;
                while (!cancelled && (n = in.readNBytes(buf, 0, buf.length)) > 0) {
                    while (paused && !cancelled) {
                        out.setPaused(true);
                        Thread.sleep(30);
                    }
                    if (cancelled) break;
                    out.setPaused(false);
                    n -= n % FRAME;
                    applyGain(buf, n);
                    out.write(buf, n);
                    played = out.playedSeconds();
                    got = true;
                }
                if (!cancelled) out.drain();
                return got;
            } finally {
                sink = null;
            }
        }

        private void applyGain(byte[] b, int n) {
            float g = volume / 100f;
            g *= g; // kurva lebih natural di telinga
            int peak = 0;
            for (int i = 0; i + 1 < n; i += 2) {
                int s = (short) ((b[i] & 0xff) | (b[i + 1] << 8));
                peak = Math.max(peak, Math.abs(s));
                s = (int) (s * g);
                b[i] = (byte) s;
                b[i + 1] = (byte) (s >> 8);
            }
            level = peak / 32768f;
        }
    }
}
