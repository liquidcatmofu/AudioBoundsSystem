package io.github.liquidcatmofu.abs.authorization;

/**
 * Optional authorization addon entry point. At most one provider may be registered; conflicting
 * providers are rejected rather than composed.
 */
public interface SpeechAuthorizationProvider {
    String id();

    AuthorizationProviderSession start(AuthorizationProviderEnvironment environment) throws Exception;
}
