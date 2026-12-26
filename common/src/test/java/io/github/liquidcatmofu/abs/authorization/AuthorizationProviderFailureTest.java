package io.github.liquidcatmofu.abs.authorization;

import io.github.liquidcatmofu.abs.library.FolderAccess;
import io.github.liquidcatmofu.abs.library.LibraryFolder;
import io.github.liquidcatmofu.abs.speech.PronunciationDictionarySnapshot;
import io.github.liquidcatmofu.abs.speech.SpeechCatalogSnapshot;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuthorizationProviderFailureTest {
    private static final Instant NOW = Instant.parse("2026-12-23T00:00:00Z");
    private static final AuthorizationProviderEnvironment ENVIRONMENT =
            new AuthorizationProviderEnvironment() {
                @Override
                public ManagementStateSnapshot snapshot() {
                    return ManagementStateSnapshot.empty();
                }

                @Override
                public ManagementStateSnapshot transact(SpeechActorRef actor, AuthorizationScope scope,
                                                        String action, String targetId,
                                                        java.util.Map<String, String> details,
                                                        java.util.function.UnaryOperator<ManagementStateContent> mutation) {
                    throw new UnsupportedOperationException();
                }
            };

    @Test
    void initializationFailureFailsClosedWithDiagnosticAndNeverFallsBackToStandardAllow() {
        SpeechAuthorizationProvider provider = new SpeechAuthorizationProvider() {
            @Override
            public String id() {
                return "failing_test_provider";
            }

            @Override
            public AuthorizationProviderSession start(AuthorizationProviderEnvironment environment) {
                throw new IllegalStateException("boom");
            }
        };
        SpeechAuthorizationServiceRegistry.registerProvider(provider);
        final SpeechAuthorizationService[] holder = new SpeechAuthorizationService[1];
        try {
            final SpeechAuthorizationService service = holder[0] = SpeechAuthorizationServiceRegistry.startServer(ENVIRONMENT);
            AuthorizationCapabilities capabilities = SpeechAuthorizationServiceRegistry.capabilities();
            assertTrue(capabilities.failed());
            assertEquals("AUTHORIZATION_PROVIDER_FAILED", capabilities.failureCode().orElseThrow());
            assertFalse(capabilities.detailedAuthorization());

            SpeechAuthorizationDecision decision = service.check(null, SpeechPermission.SPEECH_VIEW, NOW);
            assertFalse(decision.allowed());
            assertEquals("AUTHORIZATION_PROVIDER_UNAVAILABLE", decision.code());
            assertThrows(SecurityException.class, () -> service.issueHandle(
                    SpeechActorRef.player(UUID.randomUUID()),
                    new SpeechAuthorizationScope(SpeechScope.publicScope()), NOW));
            SpeechAuthorizationDecision evaluated = SpeechAuthorizationServiceRegistry.evaluate(
                    ManagementStateSnapshot.empty(),
                    new SpeechAuthorizationRequest(SpeechActorRef.player(UUID.randomUUID()), false,
                            new SpeechAuthorizationScope(SpeechScope.publicScope()),
                            SpeechPermission.SPEECH_VIEW, NOW));
            assertFalse(evaluated.allowed());
            assertEquals("AUTHORIZATION_PROVIDER_UNAVAILABLE", evaluated.code());

            LibraryFolder folder = new LibraryFolder("music", "Music", null, UUID.randomUUID(),
                    "Owner", null, 0, 0);
            assertEquals(FolderAccess.DENIED,
                    SpeechAuthorizationServiceRegistry.libraryPolicy().evaluate(folder, UUID.randomUUID(), true, null));
            assertThrows(AuthorizationFeatureUnavailableException.class,
                    () -> SpeechAuthorizationServiceRegistry.requireFeature("organization"));
        } finally {
            SpeechAuthorizationServiceRegistry.clear(holder[0]);
            SpeechAuthorizationServiceRegistry.unregisterProvider(provider);
        }
        assertFalse(SpeechAuthorizationServiceRegistry.capabilities().failed());
    }

    @Test
    void providerDecisionExceptionDeniesInsteadOfAllowing() {
        SpeechAuthorizationProvider provider = new SpeechAuthorizationProvider() {
            @Override
            public String id() {
                return "throwing_test_provider";
            }

            @Override
            public AuthorizationProviderSession start(AuthorizationProviderEnvironment environment) {
                SpeechAuthorizationService broken = new SpeechAuthorizationService() {
                    @Override public SpeechAccessHandle issueHandle(SpeechActorRef actor, AuthorizationScope scope, Instant now) {
                        throw new IllegalStateException("issue failed");
                    }
                    @Override public SpeechAccessHandle issueOperatorHandle(SpeechActorRef actor, AuthorizationScope scope, Instant now) {
                        throw new IllegalStateException("issue failed");
                    }
                    @Override public SpeechAuthorizationDecision check(SpeechAccessHandle access, SpeechPermission permission, Instant now) {
                        throw new IllegalStateException("check failed");
                    }
                    @Override public SpeechAuthorizationDecision evaluate(ManagementStateSnapshot snapshot, SpeechAuthorizationRequest request) {
                        throw new IllegalStateException("evaluate failed");
                    }
                    @Override public SpeechAuthorizationDecision checkUnowned(SpeechActorRef actor, boolean operator, SpeechPermission permission, Instant now) {
                        throw new IllegalStateException("unowned failed");
                    }
                    @Override public SpeechActorRef actor(SpeechAccessHandle access, Instant now) {
                        throw new IllegalStateException("actor failed");
                    }
                    @Override public AuthorizationScope scope(SpeechAccessHandle access, Instant now) {
                        throw new IllegalStateException("scope failed");
                    }
                    @Override public boolean canCancel(SpeechAccessHandle access, SpeechActorRef submittedBy, AuthorizationScope requestScope, Instant now) {
                        throw new IllegalStateException("cancel failed");
                    }
                };
                LibraryPolicy brokenPolicy = new LibraryPolicy() {
                    @Override public String id() { return "broken"; }
                    @Override public FolderAccess evaluate(LibraryFolder folder, UUID player, boolean operator,
                                                           io.github.liquidcatmofu.authorization.api.OrganizationDirectory.Snapshot directory) {
                        throw new IllegalStateException("library failed");
                    }
                    @Override public FolderAccess execution(LibraryFolder folder, WorldObjectOwner owner,
                                                           io.github.liquidcatmofu.authorization.api.OrganizationDirectory.Snapshot directory) {
                        throw new IllegalStateException("library failed");
                    }
                };
                return new AuthorizationProviderSession() {
                    @Override public SpeechAuthorizationService authorization() { return broken; }
                    @Override public ManagementServices management() { return StandardManagementServices.create(); }
                    @Override public LibraryPolicy libraryPolicy() { return brokenPolicy; }
                };
            }
        };
        SpeechAuthorizationServiceRegistry.registerProvider(provider);
        final SpeechAuthorizationService[] holder = new SpeechAuthorizationService[1];
        try {
            final SpeechAuthorizationService service = holder[0] = SpeechAuthorizationServiceRegistry.startServer(ENVIRONMENT);
            assertFalse(SpeechAuthorizationServiceRegistry.capabilities().failed());
            SpeechAuthorizationDecision checked = service.check(null, SpeechPermission.SPEECH_VIEW, NOW);
            assertFalse(checked.allowed());
            assertEquals("AUTHORIZATION_PROVIDER_FAILURE", checked.code());
            SpeechAuthorizationDecision evaluated = service.evaluate(ManagementStateSnapshot.empty(),
                    new SpeechAuthorizationRequest(SpeechActorRef.player(UUID.randomUUID()), true,
                            new SpeechAuthorizationScope(SpeechScope.publicScope()),
                            SpeechPermission.SPEECH_VIEW, NOW));
            assertFalse(evaluated.allowed());
            assertEquals("AUTHORIZATION_PROVIDER_FAILURE", evaluated.code());
            assertFalse(service.checkUnowned(SpeechActorRef.player(UUID.randomUUID()), true,
                    SpeechPermission.WORLD_OBJECT_CONFIGURE, NOW).allowed());
            SecurityException issued = assertThrows(SecurityException.class,
                    () -> service.issueOperatorHandle(SpeechActorRef.player(UUID.randomUUID()),
                            new SpeechAuthorizationScope(SpeechScope.publicScope()), NOW));
            assertTrue(issued.getMessage().startsWith("AUTHORIZATION_PROVIDER_FAILURE"));
            assertFalse(service.canCancel(null, null, null, NOW));
            LibraryFolder folder = new LibraryFolder("music", "Music", null, UUID.randomUUID(),
                    "Owner", null, 0, 0);
            assertEquals(FolderAccess.DENIED,
                    SpeechAuthorizationServiceRegistry.libraryPolicy().evaluate(folder, UUID.randomUUID(), true, null));
        } finally {
            SpeechAuthorizationServiceRegistry.clear(holder[0]);
            SpeechAuthorizationServiceRegistry.unregisterProvider(provider);
        }
    }

    @Test
    void standardModeEvaluatesAuthorityFromTheExactSuppliedSnapshot() {
        ManagementStateSnapshot empty = ManagementStateSnapshot.empty();
        SpeechAuthorizationRequest actor = new SpeechAuthorizationRequest(
                SpeechActorRef.player(UUID.randomUUID()), false,
                new SpeechAuthorizationScope(SpeechScope.publicScope()),
                SpeechPermission.CATALOG_REVIEW, NOW,
                SpeechResourceDescriptor.scopeOnly("scope"));
        // The default service is available when no provider is registered.
        SpeechAuthorizationServiceRegistry.get().ifPresent(SpeechAuthorizationServiceRegistry::clear);
        SpeechAuthorizationDecision decision = SpeechAuthorizationServiceRegistry.evaluate(empty, actor);
        assertFalse(decision.allowed());
        assertEquals("REVIEW_WORKFLOW_UNAVAILABLE", decision.code());
        assertTrue(SpeechAuthorizationServiceRegistry.capabilities().allowEditOthers());
    }
}
