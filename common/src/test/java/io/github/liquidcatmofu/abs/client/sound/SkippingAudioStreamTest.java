package io.github.liquidcatmofu.abs.client.sound;

import net.minecraft.client.sounds.AudioStream;
import org.junit.jupiter.api.Test;

import javax.sound.sampled.AudioFormat;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

class SkippingAudioStreamTest {
    @Test
    void skipsDecodedFramesBeforeReturningAudio() throws IOException {
        byte[] pcm = new byte[] {0, 1, 2, 3, 4, 5, 6, 7, 8, 9};
        AudioFormat format = new AudioFormat(2.0F, 16, 1, true, false);

        try (SkippingAudioStream stream = new SkippingAudioStream(
                new ByteArrayAudioStream(format, pcm, null), 1.0F, 0L, () -> 0L)) {
            ByteBuffer result = stream.read(4);
            byte[] actual = new byte[result.remaining()];
            result.get(actual);
            assertArrayEquals(new byte[] {4, 5, 6, 7}, actual);
        }
    }

    @Test
    void compensatesForTimeSpentDecodingSkippedAudio() throws IOException {
        byte[] pcm = new byte[] {0, 1, 2, 3, 4, 5, 6, 7, 8, 9};
        AudioFormat format = new AudioFormat(2.0F, 16, 1, true, false);
        AtomicLong clock = new AtomicLong();

        try (SkippingAudioStream stream = new SkippingAudioStream(
                new ByteArrayAudioStream(format, pcm, () -> clock.addAndGet(500_000_000L)),
                1.0F, 0L, clock::get)) {
            ByteBuffer result = stream.read(4);
            byte[] actual = new byte[result.remaining()];
            result.get(actual);
            assertArrayEquals(new byte[] {6, 7}, actual);
        }
    }

    @Test
    void reportsDelayAfterFirstAudioBufferWasPrepared() throws IOException {
        byte[] pcm = new byte[] {0, 1, 2, 3, 4, 5, 6, 7};
        AudioFormat format = new AudioFormat(2.0F, 16, 1, true, false);
        AtomicLong clock = new AtomicLong();

        try (SkippingAudioStream stream = new SkippingAudioStream(
                new ByteArrayAudioStream(format, pcm, null), 1.0F, 0L, clock::get)) {
            stream.read(2);
            clock.addAndGet(250_000_000L);
            assertEquals(0.25F, stream.getStartupDelaySeconds());
        }
    }

    private static final class ByteArrayAudioStream implements AudioStream {
        private final AudioFormat format;
        private final ByteBuffer data;
        private final Runnable onRead;

        private ByteArrayAudioStream(AudioFormat format, byte[] data, Runnable onRead) {
            this.format = format;
            this.data = ByteBuffer.wrap(data);
            this.onRead = onRead;
        }

        @Override
        public AudioFormat getFormat() {
            return format;
        }

        @Override
        public ByteBuffer read(int capacity) {
            if (onRead != null) onRead.run();
            if (!data.hasRemaining()) return null;
            int length = Math.min(capacity, data.remaining());
            ByteBuffer result = data.slice();
            result.limit(length);
            data.position(data.position() + length);
            return result;
        }

        @Override
        public void close() {}
    }
}
