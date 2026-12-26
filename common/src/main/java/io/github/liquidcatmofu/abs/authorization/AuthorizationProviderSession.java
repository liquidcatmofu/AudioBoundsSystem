package io.github.liquidcatmofu.abs.authorization;

/** Per-world services created from a registered authorization provider. */
public interface AuthorizationProviderSession extends AutoCloseable {
    SpeechAuthorizationService authorization();

    ManagementServices management();

    LibraryPolicy libraryPolicy();

    @Override
    default void close() throws Exception {
    }
}
