package io.github.liquidcatmofu.abs.authorization;

import java.io.IOException;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Compatibility facade for the old Public grant service name. The detailed implementation now
 * lives in the optional ABS Permissions addon; calls are forwarded to the registered management
 * session and fail with a clear feature diagnostic when the addon is not installed.
 */
public final class PublicGrantManagementService implements PublicGrantManagement {
    private static final Set<SpeechPermission> PUBLIC_GRANTABLE = Set.of(
            SpeechPermission.SPEECH_VIEW,
            SpeechPermission.SPEECH_RESOLVE_APPROVED,
            SpeechPermission.SPEECH_SYNTHESIZE,
            SpeechPermission.PRONUNCIATION_EDIT,
            SpeechPermission.PRONUNCIATION_REVIEW,
            SpeechPermission.CATALOG_REVIEW,
            SpeechPermission.PREPARATION_JOB_MANAGE,
            SpeechPermission.PRODUCTION_PACK_MANAGE);

    public PublicGrantManagementService() {}

    private static PublicGrantManagement delegate() {
        SpeechAuthorizationServiceRegistry.requireFeature("grants");
        return SpeechAuthorizationServiceRegistry.management().grants();
    }

    public AuthorizationGrant grant(SpeechActorRef operator, boolean operatorAuthority,
                                    SpeechActorRef subject, Set<SpeechPermission> permissions,
                                    java.time.Instant now, Optional<java.time.Instant> expiresAt,
                                    Optional<String> reason) throws IOException {
        return delegate().grant(operator, operatorAuthority, subject, permissions, now, expiresAt, reason);
    }

    public AuthorizationGrant revoke(SpeechActorRef operator, boolean operatorAuthority,
                                     UUID grantId, Optional<String> reason) throws IOException {
        return delegate().revoke(operator, operatorAuthority, grantId, reason);
    }

    public List<AuthorizationGrant> list(SpeechActorRef operator, boolean operatorAuthority) {
        return delegate().list(operator, operatorAuthority);
    }

    public static Set<SpeechPermission> publicGrantablePermissions() {
        return PUBLIC_GRANTABLE;
    }

    static Set<SpeechPermission> validateGrantable(Set<SpeechPermission> permissions) {
        if (permissions == null || permissions.isEmpty()) {
            throw new IllegalArgumentException("at least one Public permission is required");
        }
        EnumSet<SpeechPermission> accepted = EnumSet.copyOf(permissions);
        if (!PUBLIC_GRANTABLE.containsAll(accepted)) {
            EnumSet<SpeechPermission> forbidden = EnumSet.copyOf(accepted);
            forbidden.removeAll(PUBLIC_GRANTABLE);
            throw new IllegalArgumentException("permission is not grantable in Public scope: " + forbidden);
        }
        return Set.copyOf(accepted);
    }
}
