package io.github.liquidcatmofu.abs.client.sound;

import net.minecraft.client.sounds.AudioStream;

import javax.sound.sampled.AudioFormat;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.function.LongSupplier;

public final class SkippingAudioStream implements AudioStream {
    private static final int MAX_SKIP_CHUNK_BYTES = 256 * 1024;
    private static final double NANOS_PER_SECOND = 1_000_000_000.0D;

    private final AudioStream delegate;
    private final double initialOffsetSeconds;
    private final long referenceNanos;
    private final LongSupplier nanoTime;
    private final float frameRate;
    private final int frameSize;
    private long skippedBytes;
    private boolean started;
    private long firstAudioReadyNanos = -1L;

    public SkippingAudioStream(AudioStream delegate, float offsetSeconds, long referenceNanos) {
        this(delegate, offsetSeconds, referenceNanos, System::nanoTime);
    }

    SkippingAudioStream(AudioStream delegate, float offsetSeconds, long referenceNanos,
                        LongSupplier nanoTime) {
        this.delegate = delegate;
        AudioFormat format = delegate.getFormat();
        this.initialOffsetSeconds = Math.max(0.0F, offsetSeconds);
        this.referenceNanos = referenceNanos;
        this.nanoTime = nanoTime;
        this.frameRate = format.getFrameRate();
        this.frameSize = format.getFrameSize();
    }

    @Override
    public AudioFormat getFormat() {
        return delegate.getFormat();
    }

    @Override
    public ByteBuffer read(int capacity) throws IOException {
        if (started) {
            return delegate.read(capacity);
        }

        while (true) {
            long remainingSkipBytes = Math.max(0L, targetSkipBytes() - skippedBytes);
            if (remainingSkipBytes == 0L) {
                started = true;
                return markFirstAudioReady(delegate.read(capacity));
            }
            long requested = Math.min(remainingSkipBytes + Math.max(0, capacity), MAX_SKIP_CHUNK_BYTES);
            ByteBuffer decoded = delegate.read((int) Math.max(1L, requested));
            if (decoded == null || !decoded.hasRemaining()) {
                return decoded;
            }

            int skipped = (int) Math.min(
                    Math.max(0L, targetSkipBytes() - skippedBytes), decoded.remaining());
            decoded.position(decoded.position() + skipped);
            skippedBytes += skipped;
            if (decoded.hasRemaining()) {
                started = true;
                return markFirstAudioReady(decoded.slice());
            }
        }
    }

    public float getStartupDelaySeconds() {
        if (firstAudioReadyNanos < 0L) return 0.0F;
        long elapsedNanos = Math.max(0L, nanoTime.getAsLong() - firstAudioReadyNanos);
        return (float) (elapsedNanos / NANOS_PER_SECOND);
    }

    private ByteBuffer markFirstAudioReady(ByteBuffer decoded) {
        if (decoded != null && decoded.hasRemaining() && firstAudioReadyNanos < 0L) {
            firstAudioReadyNanos = nanoTime.getAsLong();
        }
        return decoded;
    }

    private long targetSkipBytes() {
        long elapsedNanos = Math.max(0L, nanoTime.getAsLong() - referenceNanos);
        double targetSeconds = initialOffsetSeconds + elapsedNanos / NANOS_PER_SECOND;
        return (long) (targetSeconds * frameRate) * frameSize;
    }

    @Override
    public void close() throws IOException {
        delegate.close();
    }
}
