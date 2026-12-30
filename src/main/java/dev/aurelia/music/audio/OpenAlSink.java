package dev.aurelia.music.audio;

import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.util.ArrayDeque;

import static org.lwjgl.openal.AL10.*;
import static org.lwjgl.openal.AL11.AL_SAMPLE_OFFSET;
import static org.lwjgl.openal.ALC10.alcGetCurrentContext;

/** Menumpang context OpenAL milik Minecraft (untuk Android). */
public final class OpenAlSink implements AudioSink {
    private static final int RATE = 48000, BUFFERS = 8, CHUNK = 4096;

    private final ByteBuffer staging = MemoryUtil.memAlloc(CHUNK);
    private final ArrayDeque<Integer> free = new ArrayDeque<>();
    private final int[] buffers = new int[BUFFERS];
    private final int[] sizes = new int[BUFFERS];
    private long context;
    private int source;
    private long processedBytes;
    private boolean paused;
    private volatile boolean aborted;

    public OpenAlSink() {
        ensureContext();
    }

    /** Buat ulang source jika sound engine Minecraft di-reload (ganti device, dsb). */
    private boolean ensureContext() {
        long current = alcGetCurrentContext();
        if (current == 0) return false;
        if (current == context) return true;
        alGetError();
        source = alGenSources();
        if (alGetError() != AL_NO_ERROR) throw new IllegalStateException("Source OpenAL habis");
        alSourcei(source, AL_SOURCE_RELATIVE, AL_TRUE);
        free.clear();
        for (int i = 0; i < BUFFERS; i++) {
            buffers[i] = alGenBuffers();
            free.add(i);
        }
        context = current;
        return true;
    }

    private void reclaim() {
        for (int n = alGetSourcei(source, AL_BUFFERS_PROCESSED); n > 0; n--) {
            int id = alSourceUnqueueBuffers(source);
            for (int i = 0; i < BUFFERS; i++) {
                if (buffers[i] == id) {
                    processedBytes += sizes[i];
                    free.add(i);
                }
            }
        }
    }

    private void play() {
        if (!paused && alGetSourcei(source, AL_SOURCE_STATE) != AL_PLAYING) alSourcePlay(source);
    }

    @Override
    public void write(byte[] pcm, int length) throws InterruptedException {
        while (!aborted) {
            if (ensureContext()) {
                reclaim();
                if (!free.isEmpty()) break;
                play();
            }
            Thread.sleep(5);
        }
        if (aborted || length == 0) return;
        int i = free.poll();
        staging.clear();
        staging.put(pcm, 0, length).flip(); // PCM LE, sama dengan native ARM/x86
        alBufferData(buffers[i], AL_FORMAT_STEREO16, staging, RATE);
        sizes[i] = length;
        alSourceQueueBuffers(source, buffers[i]);
        if (BUFFERS - free.size() >= 3) play(); // isi awal supaya tidak putus-putus
    }

    @Override
    public void setPaused(boolean value) {
        if (value == paused || !ensureContext()) return;
        paused = value;
        if (value) alSourcePause(source);
        else alSourcePlay(source);
    }

    @Override
    public double playedSeconds() {
        if (!ensureContext()) return processedBytes / (RATE * 4.0);
        reclaim();
        return (processedBytes / 4 + alGetSourcei(source, AL_SAMPLE_OFFSET)) / (double) RATE;
    }

    @Override
    public void drain() throws InterruptedException {
        if (!ensureContext()) return;
        play();
        while (!aborted && ensureContext()) {
            int state = alGetSourcei(source, AL_SOURCE_STATE);
            if (state != AL_PLAYING && state != AL_PAUSED) break;
            Thread.sleep(10);
        }
    }

    @Override
    public void abort() {
        aborted = true;
    }

    @Override
    public void close() {
        if (context != 0 && alcGetCurrentContext() == context) {
            alSourceStop(source);
            alSourcei(source, AL_BUFFER, 0);
            alDeleteSources(source);
            for (int b : buffers) alDeleteBuffers(b);
        }
        MemoryUtil.memFree(staging);
    }
}
