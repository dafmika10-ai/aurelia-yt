package dev.aurelia.music.audio;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.SourceDataLine;

public final class JavaSoundSink implements AudioSink {
    private static final int RATE = 48000;
    private final SourceDataLine line;
    private boolean paused;

    public JavaSoundSink() throws LineUnavailableException {
        AudioFormat format = new AudioFormat(RATE, 16, 2, true, false);
        line = AudioSystem.getSourceDataLine(format);
        line.open(format, RATE * 4 / 5); // 200 ms
        line.start();
    }

    @Override
    public void write(byte[] pcm, int length) {
        line.write(pcm, 0, length);
    }

    @Override
    public void setPaused(boolean value) {
        if (value == paused) return;
        paused = value;
        if (value) line.stop();
        else line.start();
    }

    @Override
    public double playedSeconds() {
        return line.getLongFramePosition() / (double) RATE;
    }

    @Override
    public void drain() {
        line.drain();
    }

    @Override
    public void abort() {
        line.stop();
        line.flush();
    }

    @Override
    public void close() {
        line.close();
    }
}
