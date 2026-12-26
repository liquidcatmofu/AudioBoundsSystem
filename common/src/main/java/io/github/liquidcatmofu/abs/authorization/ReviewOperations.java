package io.github.liquidcatmofu.abs.authorization;

import io.github.liquidcatmofu.abs.speech.PronunciationDictionarySnapshot;
import io.github.liquidcatmofu.abs.speech.PronunciationEntry;
import io.github.liquidcatmofu.abs.speech.ReviewStatus;
import io.github.liquidcatmofu.abs.speech.SpeechAssetStatus;
import io.github.liquidcatmofu.abs.speech.SpeechCatalogEntry;
import io.github.liquidcatmofu.abs.speech.SpeechCatalogSnapshot;
import io.github.liquidcatmofu.abs.authorization.SpeechScope;
import io.github.liquidcatmofu.abs.speech.SpeechMutationGuard;

import java.io.IOException;
import java.util.Locale;
import java.util.Optional;

/** Optional review-workflow implementation supplied by the Permissions addon. */
public interface ReviewOperations {
    SpeechCatalogSnapshot reviewCatalog(
            String persistenceId, String expectedGeneration, SpeechAssetStatus decision,
            SpeechActorRef actor, SpeechMutationGuard guard, Optional<SpeechScope> suppliedScope,
            Optional<Long> expectedCatalogRevision, boolean checkObserved,
            Optional<SpeechCatalogEntry> expectedObserved, Optional<String> reason) throws IOException;

    SpeechCatalogSnapshot recoverLegacyCatalogStatus(
            String persistenceId, SpeechAssetStatus status, SpeechActorRef actor,
            SpeechMutationGuard guard, Optional<Long> expectedCatalogRevision,
            boolean checkObserved, Optional<SpeechCatalogEntry> expectedObserved,
            Optional<String> reason) throws IOException;

    PronunciationDictionarySnapshot submitPronunciation(
            String semanticId, Locale locale, SpeechActorRef actor, SpeechMutationGuard guard,
            Optional<SpeechScope> suppliedScope, Optional<Long> expectedEntryRevision,
            boolean checkObserved, Optional<PronunciationEntry> expectedObserved,
            Optional<String> reason) throws IOException;

    PronunciationDictionarySnapshot reviewPronunciation(
            String semanticId, Locale locale, ReviewStatus decision, SpeechActorRef actor,
            SpeechMutationGuard guard, Optional<SpeechScope> suppliedScope,
            Optional<Long> expectedEntryRevision, boolean checkObserved,
            Optional<PronunciationEntry> expectedObserved, Optional<String> reason) throws IOException;

    PronunciationDictionarySnapshot recoverLegacyPronunciation(
            PronunciationEntry replacement, SpeechActorRef actor, SpeechMutationGuard guard,
            Optional<Long> expectedEntryRevision, boolean checkObserved,
            Optional<PronunciationEntry> expectedObserved, Optional<String> reason) throws IOException;
}
