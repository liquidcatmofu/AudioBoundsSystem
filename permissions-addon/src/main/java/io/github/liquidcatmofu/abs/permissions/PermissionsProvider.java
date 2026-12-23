package io.github.liquidcatmofu.abs.permissions;

import io.github.liquidcatmofu.abs.authorization.*;

import java.util.Objects;

/** Per-world detailed authorization session factory. */
public final class PermissionsProvider implements SpeechAuthorizationProvider {
    public static final String ID = "abs_permissions";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public AuthorizationProviderSession start(AuthorizationProviderEnvironment environment) {
        Objects.requireNonNull(environment, "environment");
        PermissionsAuthorizationService authorization = new PermissionsAuthorizationService(environment);
        ManagementServices management = new PermissionsManagementServices(authorization, environment);
        LibraryPolicy library = new DetailedLibraryPolicy();
        return new AuthorizationProviderSession() {
            @Override
            public SpeechAuthorizationService authorization() {
                return authorization;
            }

            @Override
            public ManagementServices management() {
                return management;
            }

            @Override
            public LibraryPolicy libraryPolicy() {
                return library;
            }
        };
    }
}
