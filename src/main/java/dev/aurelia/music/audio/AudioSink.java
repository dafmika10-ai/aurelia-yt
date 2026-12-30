package dev.aurelia.music.audio;

/** Output PCM s16le 48 kHz stereo. Semua method dipanggil thread audio, kecuali abort(). */
public interface AudioSink extends AutoCloseable {
    void write(byte[] pcm, int length) throws Exception;
    void setPaused(boolean paused);
    double playedSeconds();
    void drain() throws Exception;
    void abort();
    @Override
    void close();

    interface Factory {
        AudioSink open() throws Exception;
    }
}
