package io.github.liquidcatmofu.abs.authorization;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/** Pure reauthorization on the exact content supplied by the transaction. No store calls or locks. */
final class ManagementAuthorization {
    private ManagementAuthorization() {}

    static void require(OrganizationStateContent content, SpeechActorRef actor, boolean operator,
                        AuthorizationScope scope, SpeechPermission permission, Instant now) {
        require(new ManagementStateContent(content.organizations(), content.memberships(), content.grants(),
                List.of(), io.github.liquidcatmofu.abs.speech.SpeechCatalogSnapshot.empty(),
                io.github.liquidcatmofu.abs.speech.PronunciationDictionarySnapshot.empty()),
                actor, operator, scope, permission, now);
    }

    static void require(ManagementStateContent content, SpeechActorRef actor, boolean operator,
                        AuthorizationScope scope, SpeechPermission permission, Instant now) {
        DefaultSpeechAuthorizationService service = new DefaultSpeechAuthorizationService(
                () -> new ManagementStateSnapshot(1, 0, now, content, List.of()), Duration.ofSeconds(30));
        SpeechAccessHandle access = operator ? service.issueOperatorHandle(actor, scope, now)
                : service.issueHandle(actor, scope, now);
        SpeechAuthorizationDecision decision = service.check(access, permission, now);
        if (!decision.allowed()) throw new SecurityException(decision.code() + ": " + decision.message());
    }
}
