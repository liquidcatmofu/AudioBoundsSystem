package io.github.liquidcatmofu.abs.client.sound;

import net.minecraft.client.sounds.AudioStream;

import javax.sound.sampled.AudioFormat;
import java.io.IOException;
import java.nio.ByteBuffer;

public final class SkippingAudioStream implements AudioStream {
    private static final int MAX_SKIP_CHUNK_BYTES = 256 * 1024;

    private final AudioStream delegate;
    private long remainingSkipBytes;

    public SkippingAudioStream(AudioStream delegate, float offsetSeconds) {
        this.delegate = delegate;
        AudioFormat format = delegate.getFormat();
        long framesToSkip = (long) (Math.max(0.0F, offsetSeconds) * format.getFrameRate());
        this.remainingSkipBytes = framesToSkip * format.getFrameSize();
    }

    @Override
    public AudioFormat getFormat() {
        return delegate.getFormat();
    }

    @Override
    public ByteBuffer read(int capacity) throws IOException {
        while (remainingSkipBytes > 0L) {
            long requested = Math.min(remainingSkipBytes + Math.max(0, capacity), MAX_SKIP_CHUNK_BYTES);
            ByteBuffer decoded = delegate.read((int) Math.max(1L, requested));
            if (decoded == null || !decoded.hasRemaining()) {
                return decoded;
            }

            int skipped = (int) Math.min(remainingSkipBytes, decoded.remaining());
            decoded.position(decoded.position() + skipped);
            remainingSkipBytes -= skipped;
            if (decoded.hasRemaining()) {
                return decoded.slice();
            }
        }
        return delegate.read(capacity);
    }

    @Override
    public void close() throws IOException {
        delegate.close();
    }
}
