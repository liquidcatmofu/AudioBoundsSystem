package io.github.liquidcatmofu.abs.speech;

import com.google.gson.JsonPrimitive;
import io.github.liquidcatmofu.abs.audio.AudioContent;

import java.nio.charset.StandardCharsets;
import java.text.Normalizer;

/** The only persistence identity encoding for {@link SpeechAssetKey}. */
public final class SpeechAssetKeyCanonicalizer {
    public static final int KEY_FORMAT_VERSION = 1;

    private SpeechAssetKeyCanonicalizer() {}

    public static byte[] canonicalBytes(SpeechAssetKey key) {
        if (key == null) throw new IllegalArgumentException("speech asset key is required");
        String json = "{\"locale\":" + jsonString(key.locale().toLanguageTag())
                + ",\"pronunciationRevision\":" + key.pronunciationRevision()
                + ",\"semanticId\":" + jsonString(key.semanticId())
                + ",\"synthesisProfileRevision\":" + key.synthesisProfileRevision()
                + ",\"voiceProfile\":" + jsonString(key.voiceProfile().value())
                + "}";
        return json.getBytes(StandardCharsets.UTF_8);
    }

    public static String persistenceId(SpeechAssetKey key) {
        return AudioContent.sha256(canonicalBytes(key));
    }

    private static String jsonString(String value) {
        return new JsonPrimitive(Normalizer.normalize(value, Normalizer.Form.NFC)).toString();
    }
}
