package io.github.liquidcatmofu.abs.permissions;

import io.github.liquidcatmofu.abs.AudioBoundsSystem;
import io.github.liquidcatmofu.abs.authorization.AuthorizationProviderEnvironment;
import io.github.liquidcatmofu.abs.authorization.AuthorizationProviderSession;
import io.github.liquidcatmofu.abs.authorization.SpeechAuthorizationProvider;
import io.github.liquidcatmofu.abs.authorization.SpeechAuthorizationServiceRegistry;

/** ABS Permissions optional addon entry point. */
public final class PermissionsAddon {
    public static final String MOD_ID = "abs_permissions";

    private PermissionsAddon() {}

    public static void init() {
        SpeechAuthorizationServiceRegistry.registerProvider(new PermissionsProvider());
        AudioBoundsSystem.LOGGER.info("ABS Permissions Addon initialized");
    }

    /** Registers the provider under a fresh instance; intended for tests. */
    public static PermissionsProvider installForTests() {
        PermissionsProvider provider = new PermissionsProvider();
        SpeechAuthorizationServiceRegistry.registerProvider(provider);
        return provider;
    }
}
