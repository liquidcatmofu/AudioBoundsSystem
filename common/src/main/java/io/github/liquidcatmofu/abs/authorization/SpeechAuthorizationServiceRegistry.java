package io.github.liquidcatmofu.abs.authorization;

import io.github.liquidcatmofu.abs.AudioBoundsSystem;
import io.github.liquidcatmofu.abs.config.WorldOwnershipConfig;

import java.io.IOException;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.function.UnaryOperator;

/**
 * Single authorization connection point. It holds one active per-world service and one optional
 * registered provider. Providers are never combined; a failed provider never falls back to the
 * standard allow policy.
 */
public final class SpeechAuthorizationServiceRegistry {
    private static SpeechAuthorizationService service;
    private static ManagementServices management;
    private static LibraryPolicy libraryPolicy;
    private static AuthorizationCapabilities capabilities;
    private static SpeechAuthorizationProvider provider;
    private static AuthorizationProviderSession activeSession;
    private static String activeProviderId;

    private static final AuthorizationProviderEnvironment PRODUCTION_ENVIRONMENT =
            new AuthorizationProviderEnvironment() {
                @Override
                public ManagementStateSnapshot snapshot() {
                    return ManagementState.snapshot();
                }

                @Override
                public ManagementStateSnapshot transact(SpeechActorRef actor, AuthorizationScope scope,
                                                        String action, String targetId,
                                                        Map<String, String> details,
                                                        UnaryOperator<ManagementStateContent> mutation)
                        throws IOException {
                    return ManagementState.transact(actor, scope, action, targetId, details, mutation);
                }
            };

    private SpeechAuthorizationServiceRegistry() {}

    /** Registers the single optional authorization provider (normally during mod initialization). */
    public static synchronized void registerProvider(SpeechAuthorizationProvider replacement) {
        if (replacement == null) throw new IllegalArgumentException("authorization provider is required");
        if (replacement.id() == null || replacement.id().isBlank()) {
            throw new IllegalArgumentException("authorization provider id is required");
        }
        if (provider != null && provider != replacement
                && !provider.id().equals(replacement.id())) {
            throw new IllegalStateException("an authorization provider is already registered: " + provider.id());
        }
        provider = replacement;
    }

    public static synchronized void unregisterProvider(SpeechAuthorizationProvider expected) {
        if (provider == expected) provider = null;
    }

    public static synchronized Optional<String> providerId() {
        return Optional.ofNullable(provider == null ? null : provider.id());
    }

    public static synchronized SpeechAuthorizationService startServer() {
        return startServer(PRODUCTION_ENVIRONMENT);
    }

    /** Creates a fresh per-world session. Old handles are invalidated by the new issuer identity. */
    public static synchronized SpeechAuthorizationService startServer(
            AuthorizationProviderEnvironment environment) {
        if (environment == null) throw new IllegalArgumentException("provider environment is required");
        closeActiveSession();
        clearActiveState();
        if (provider == null) {
            service = new DefaultSpeechAuthorizationService();
            management = StandardManagementServices.create();
            libraryPolicy = StandardLibraryPolicy.INSTANCE;
            capabilities = AuthorizationCapabilities.standard(WorldOwnershipConfig.allowEditOthers());
            activeProviderId = "abs-standard";
            return service;
        }
        String providerId = provider.id();
        AuthorizationProviderSession session = null;
        try {
            session = provider.start(environment);
            if (session == null || session.authorization() == null || session.management() == null
                    || session.libraryPolicy() == null) {
                throw new IllegalStateException("provider returned an incomplete session");
            }
            SpeechAuthorizationService guarded =
                    new GuardedSpeechAuthorizationService(providerId, session.authorization());
            activeSession = session;
            activeProviderId = providerId;
            service = guarded;
            management = session.management();
            libraryPolicy = new GuardedLibraryPolicy(session.libraryPolicy());
            capabilities = AuthorizationCapabilities.detailed(providerId);
            AudioBoundsSystem.LOGGER.info("ABS: authorization provider '{}' initialized", providerId);
            return service;
        } catch (Throwable failure) {
            if (session != null) {
                try {
                    session.close();
                } catch (Throwable closeFailure) {
                    failure.addSuppressed(closeFailure);
                }
            }
            AudioBoundsSystem.LOGGER.error(
                    "ABS: authorization provider '{}' failed to initialize; all guarded operations are denied",
                    providerId, failure);
            String message = safeFailureMessage(failure);
            clearActiveState();
            activeProviderId = providerId;
            service = new FailingSpeechAuthorizationService(providerId, message);
            management = new FailedManagementServices("AUTHORIZATION_PROVIDER_FAILED", message);
            libraryPolicy = DenyingLibraryPolicy.INSTANCE;
            capabilities = AuthorizationCapabilities.failed(providerId,
                    "AUTHORIZATION_PROVIDER_FAILED", message);
            return service;
        }
    }

    /** Legacy/test installation of a single authorization service. */
    public static synchronized void set(SpeechAuthorizationService replacement) {
        if (replacement == null) throw new IllegalArgumentException("authorization service is required");
        if (service != null && service != replacement) {
            throw new IllegalStateException("authorization service is already registered");
        }
        if (service != replacement) {
            closeActiveSession();
            service = replacement;
            management = StandardManagementServices.create();
            libraryPolicy = StandardLibraryPolicy.INSTANCE;
            capabilities = AuthorizationCapabilities.standard(WorldOwnershipConfig.allowEditOthers());
            activeProviderId = "abs-standard";
        }
    }

    /** Installs a complete session supplied by an authorization provider. */
    public static synchronized void set(SpeechAuthorizationService replacement,
                                       ManagementServices replacementManagement,
                                       LibraryPolicy replacementPolicy,
                                       AuthorizationCapabilities replacementCapabilities) {
        if (replacement == null || replacementManagement == null || replacementPolicy == null
                || replacementCapabilities == null) {
            throw new IllegalArgumentException("authorization session is incomplete");
        }
        if (service != null && service != replacement) {
            throw new IllegalStateException("authorization service is already registered");
        }
        if (service != replacement) {
            closeActiveSession();
            service = replacement;
            management = replacementManagement;
            libraryPolicy = replacementPolicy;
            capabilities = replacementCapabilities;
            activeProviderId = replacementCapabilities.providerId();
        }
    }

    public static synchronized Optional<SpeechAuthorizationService> get() {
        return Optional.ofNullable(service);
    }

    public static synchronized SpeechAuthorizationService currentOrStandard() {
        return service != null ? service : new DefaultSpeechAuthorizationService();
    }

    public static synchronized void clear(SpeechAuthorizationService expected) {
        if (service == expected) {
            closeActiveSession();
            clearActiveState();
        }
    }

    public static synchronized ManagementServices management() {
        if (management == null) throw new IllegalStateException("speech authorization service is not registered");
        return management;
    }

    public static synchronized LibraryPolicy libraryPolicy() {
        return libraryPolicy != null ? libraryPolicy : StandardLibraryPolicy.INSTANCE;
    }

    public static synchronized AuthorizationCapabilities capabilities() {
        return capabilities != null
                ? capabilities
                : AuthorizationCapabilities.standard(WorldOwnershipConfig.allowEditOthers());
    }

    public static synchronized void requireFeature(String feature) {
        AuthorizationCapabilities current = capabilities();
        if (current.failed()) {
            throw new AuthorizationFeatureUnavailableException(
                    "AUTHORIZATION_PROVIDER_FAILED",
                    current.failureMessage().orElse("Authorization provider is unavailable"));
        }
        if (!current.hasDetailedFeature(feature)) {
            throw new AuthorizationFeatureUnavailableException(
                    StandardManagementServices.codeFor(feature),
                    featureMessage(feature));
        }
    }

    public static synchronized boolean detailedAuthorization() {
        AuthorizationCapabilities current = capabilities();
        return !current.failed() && current.detailedAuthorization();
    }

    /** Evaluates against the supplied exact snapshot through the single active provider. */
    public static synchronized SpeechAuthorizationDecision evaluate(
            ManagementStateSnapshot snapshot, SpeechAuthorizationRequest request) {
        SpeechAuthorizationService active = service;
        if (active == null) {
            return new DefaultSpeechAuthorizationService(() -> snapshot,
                    DefaultSpeechAuthorizationService.DEFAULT_HANDLE_LIFETIME).evaluate(snapshot, request);
        }
        try {
            return active.evaluate(snapshot, request);
        } catch (RuntimeException failure) {
            AudioBoundsSystem.LOGGER.error("ABS: authorization evaluation failed; denying operation", failure);
            return SpeechAuthorizationDecision.deny(
                    "AUTHORIZATION_PROVIDER_FAILURE", "Authorization evaluation failed");
        }
    }

    /** Returns a stable proxy for services constructed before a world has started. */
    public static SpeechAuthorizationService delegating() {
        return DelegatingService.INSTANCE;
    }

    private static String featureMessage(String feature) {
        return switch (feature) {
            case "organization" -> "Organization management is provided by the ABS Permissions addon";
            case "grants" -> "Public grants are provided by the ABS Permissions addon";
            case "transfer" -> "Ownership transfer is provided by the ABS Permissions addon";
            case "library_acl" -> "Library ACL management is provided by the ABS Permissions addon";
            case "review" -> "Review workflow is provided by the ABS Permissions addon";
            default -> "This feature is provided by the ABS Permissions addon";
        };
    }

    private static String safeFailureMessage(Throwable failure) {
        String message = failure == null ? null : failure.getMessage();
        if (message == null || message.isBlank()) {
            return failure == null ? "initialization failed" : failure.getClass().getSimpleName();
        }
        return message.length() > 300 ? message.substring(0, 300) : message;
    }

    private static void closeActiveSession() {
        AuthorizationProviderSession session = activeSession;
        activeSession = null;
        if (session != null) {
            try {
                session.close();
            } catch (Throwable failure) {
                AudioBoundsSystem.LOGGER.warn("ABS: authorization provider session close failed", failure);
            }
        }
    }

    private static void clearActiveState() {
        service = null;
        management = null;
        libraryPolicy = null;
        capabilities = null;
        activeProviderId = null;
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
        public SpeechAuthorizationDecision evaluate(ManagementStateSnapshot snapshot,
                                                    SpeechAuthorizationRequest request) {
            return requireService().evaluate(snapshot, request);
        }

        @Override
        public SpeechAuthorizationDecision checkUnowned(SpeechActorRef actor, boolean operator,
                                                        SpeechPermission permission, Instant now) {
            return requireService().checkUnowned(actor, operator, permission, now);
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
