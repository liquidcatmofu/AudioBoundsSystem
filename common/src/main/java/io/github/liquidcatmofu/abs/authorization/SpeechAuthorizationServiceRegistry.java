package io.github.liquidcatmofu.abs.authorization;

import java.time.Instant;
import java.util.Optional;

public final class SpeechAuthorizationServiceRegistry {
    private static SpeechAuthorizationService service;
    private static ManagementServices management;

    private SpeechAuthorizationServiceRegistry() {}

    public static synchronized void set(SpeechAuthorizationService replacement) {
        if (replacement == null) throw new IllegalArgumentException("authorization service is required");
        if (service != null && service != replacement) {
            throw new IllegalStateException("authorization service is already registered");
        }
        if (service != replacement) {
            ManagementServices next = ABSManagementServices.create(replacement);
            service = replacement;
            management = next;
        }
    }

    public static synchronized Optional<SpeechAuthorizationService> get() {
        return Optional.ofNullable(service);
    }

    public static synchronized void clear(SpeechAuthorizationService expected) {
        if (service == expected) { service = null; management = null; }
    }

    public static synchronized ManagementServices management() {
        if (management == null) throw new IllegalStateException("speech authorization service is not registered");
        return management;
    }

    /** Returns a stable proxy for services constructed before a world has started. */
    public static SpeechAuthorizationService delegating() {
        return DelegatingService.INSTANCE;
    }

    private static SpeechAuthorizationService requireService() {
        return get().orElseThrow(() ->
                new IllegalStateException("speech authorization service is not registered"));
    }

    private enum DelegatingService implements SpeechAuthorizationService {
        INSTANCE;

        @Override
        public SpeechAccessHandle issueHandle(SpeechActorRef actor, AuthorizationScope scope, Instant now) {
            return requireService().issueHandle(actor, scope, now);
        }

        @Override
        public SpeechAccessHandle issueOperatorHandle(
                SpeechActorRef actor, AuthorizationScope scope, Instant now) {
            return requireService().issueOperatorHandle(actor, scope, now);
        }

        @Override
        public SpeechAuthorizationDecision check(
                SpeechAccessHandle access, SpeechPermission permission, Instant now) {
            return requireService().check(access, permission, now);
        }

        @Override
        public SpeechActorRef actor(SpeechAccessHandle access, Instant now) {
            return requireService().actor(access, now);
        }

        @Override
        public AuthorizationScope scope(SpeechAccessHandle access, Instant now) {
            return requireService().scope(access, now);
        }

        @Override
        public boolean canCancel(SpeechAccessHandle access, SpeechActorRef submittedBy,
                                 AuthorizationScope requestScope, Instant now) {
            return requireService().canCancel(access, submittedBy, requestScope, now);
        }
    }
}
