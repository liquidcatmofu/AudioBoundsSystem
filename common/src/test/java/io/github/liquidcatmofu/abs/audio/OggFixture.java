package io.github.liquidcatmofu.abs.audio;

/** Minimal page with a Vorbis signature, sample rate and terminal granule for duration tests. */
public final class OggFixture {
    private OggFixture() {}

    public static byte[] ogg(int seconds) {
        var page = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        page.putInt(0x5367674f).putLong(6, 48000L * seconds).position(26);
        page.put((byte) 1).put((byte) 16).put((byte) 1).put("vorbis".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        return page.putInt(40, 48000).array();
    }
}
