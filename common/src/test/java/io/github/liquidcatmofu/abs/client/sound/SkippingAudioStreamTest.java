package io.github.liquidcatmofu.abs.client.sound;

import net.minecraft.client.sounds.AudioStream;
import org.junit.jupiter.api.Test;

import javax.sound.sampled.AudioFormat;
import java.io.IOException;
import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

class SkippingAudioStreamTest {
    @Test
    void skipsDecodedFramesBeforeReturningAudio() throws IOException {
        byte[] pcm = new byte[] {0, 1, 2, 3, 4, 5, 6, 7, 8, 9};
        AudioFormat format = new AudioFormat(2.0F, 16, 1, true, false);

        try (SkippingAudioStream stream = new SkippingAudioStream(
                new ByteArrayAudioStream(format, pcm), 1.0F)) {
            ByteBuffer result = stream.read(4);
            byte[] actual = new byte[result.remaining()];
            result.get(actual);
            assertArrayEquals(new byte[] {4, 5, 6, 7}, actual);
        }
    }

    private static final class ByteArrayAudioStream implements AudioStream {
        private final AudioFormat format;
        private final ByteBuffer data;

        private ByteArrayAudioStream(AudioFormat format, byte[] data) {
            this.format = format;
            this.data = ByteBuffer.wrap(data);
        }

        @Override
        public AudioFormat getFormat() {
            return format;
        }

        @Override
        public ByteBuffer read(int capacity) {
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
