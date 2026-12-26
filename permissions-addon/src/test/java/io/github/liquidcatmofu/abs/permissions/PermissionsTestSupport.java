package io.github.liquidcatmofu.abs.permissions;

import io.github.liquidcatmofu.abs.authorization.*;

import java.io.IOException;
import java.util.Map;
import java.util.function.UnaryOperator;

/** Test helper: installs the real addon provider session into the single registry for a test. */
public final class PermissionsTestSupport {
    private PermissionsTestSupport() {}

    public static AuthorizationProviderEnvironment managementStateEnvironment() {
        return new AuthorizationProviderEnvironment() {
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
    }

    public static PermissionsAuthorizationService installDetailed() {
        clearRegistry();
        AuthorizationProviderEnvironment environment = managementStateEnvironment();
        PermissionsProvider provider = new PermissionsProvider();
        AuthorizationProviderSession session = provider.start(environment);
        SpeechAuthorizationServiceRegistry.set(session.authorization(), session.management(),
                session.libraryPolicy(),
                AuthorizationCapabilities.detailed(PermissionsProvider.ID));
        return (PermissionsAuthorizationService) session.authorization();
    }

    public static void clearRegistry() {
        SpeechAuthorizationServiceRegistry.get().ifPresent(SpeechAuthorizationServiceRegistry::clear);
    }
}
