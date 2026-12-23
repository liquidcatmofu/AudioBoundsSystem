package io.github.liquidcatmofu.abs.authorization;

/** Raised when an organization mutation conflicts with the latest committed state. */
public class OrganizationManagementConflict extends IllegalStateException {
    public OrganizationManagementConflict(String message) {
        super(message);
    }
}
