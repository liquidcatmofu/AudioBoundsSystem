package io.github.liquidcatmofu.abs.library;

/**
 * ライブラリ参照（"lib:&lt;folderId&gt;/&lt;type&gt;/&lt;entryId&gt;"）の構築と識別。
 * type は "audio"、"tts" または "sequence"。
 */
public final class LibraryRef {
    public static final String PREFIX = "lib:";

    private LibraryRef() {}

    /** lib: 参照文字列を生成する。 */
    public static String of(String folderId, String type, String entryId) {
        return PREFIX + folderId + "/" + type + "/" + entryId;
    }

    public static boolean isLibRef(String ref) {
        return ref != null && ref.startsWith(PREFIX);
    }
}
