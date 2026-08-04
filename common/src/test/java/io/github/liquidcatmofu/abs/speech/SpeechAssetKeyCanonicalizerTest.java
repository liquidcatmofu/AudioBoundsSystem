package io.github.liquidcatmofu.abs.speech;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class SpeechAssetKeyCanonicalizerTest {
    private static final String GOLDEN_JSON = "{\"locale\":\"ja-JP\",\"pronunciationRevision\":3,"
            + "\"semanticId\":\"station.mtr:12345\",\"synthesisProfileRevision\":2,"
            + "\"voiceProfile\":\"default\"}";

    @Test
    void canonicalizesSpecificationVectorWithNamedFields() {
        SpeechAssetKey key = new SpeechAssetKey(new VoiceProfileId("default"), Locale.forLanguageTag("ja-JP"),
                "station.mtr:12345", 3, 2);

        assertArrayEquals(GOLDEN_JSON.getBytes(StandardCharsets.UTF_8),
                SpeechAssetKeyCanonicalizer.canonicalBytes(key));
        assertEquals("7a567fb4f77424662821f8a8cc9e351c90827ca7bc8565997e96315aed86ba4b",
                SpeechAssetKeyCanonicalizer.persistenceId(key));
    }

    @Test
    void nfcEquivalentValuesHaveOnePersistenceIdentity() {
        SpeechAssetKey composed = new SpeechAssetKey(new VoiceProfileId("voicé"), Locale.JAPAN,
                "café", 1, 1);
        SpeechAssetKey decomposed = new SpeechAssetKey(new VoiceProfileId("voice\u0301"), Locale.JAPAN,
                "cafe\u0301", 1, 1);

        assertEquals(SpeechAssetKeyCanonicalizer.persistenceId(composed),
                SpeechAssetKeyCanonicalizer.persistenceId(decomposed));
        assertArrayEquals(SpeechAssetKeyCanonicalizer.canonicalBytes(composed),
                SpeechAssetKeyCanonicalizer.canonicalBytes(decomposed));
    }

    @Test
    void revisionsParticipateInIdentity() {
        SpeechAssetKey revisionOne = new SpeechAssetKey(new VoiceProfileId("default"), Locale.JAPAN,
                "station:1", 1, 1);
        SpeechAssetKey revisionTwo = new SpeechAssetKey(new VoiceProfileId("default"), Locale.JAPAN,
                "station:1", 2, 1);

        assertNotEquals(SpeechAssetKeyCanonicalizer.persistenceId(revisionOne),
                SpeechAssetKeyCanonicalizer.persistenceId(revisionTwo));
    }
}
