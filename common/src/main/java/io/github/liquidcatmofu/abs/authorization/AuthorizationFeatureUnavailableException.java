package io.github.liquidcatmofu.abs.authorization;

/**
 * Raised when an operation belongs to the optional ABS Permissions feature set and the active
 * server session does not provide it. This is distinct from an ordinary permission denial.
 */
public class AuthorizationFeatureUnavailableException extends SecurityException {
    private final String code;

    public AuthorizationFeatureUnavailableException(String code, String message) {
        super(code + ": " + message);
        this.code = code;
    }

    public AuthorizationFeatureUnavailableException(String code, String message, Throwable cause) {
        super(code + ": " + message, cause);
        this.code = code;
    }

    public String code() {
        return code;
    }
}
