package io.github.liquidcatmofu.abs.authorization;

import io.github.liquidcatmofu.abs.config.WorldOwnershipConfig;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

public final class DefaultSpeechAuthorizationService implements SpeechAuthorizationService {
    public static final Duration DEFAULT_HANDLE_LIFETIME = Duration.ofSeconds(30);

    private final UUID issuerId = UUID.randomUUID();
    private final Supplier<OrganizationStateSnapshot> stateSupplier;
    private final Duration handleLifetime;
    public DefaultSpeechAuthorizationService() {
        this(ManagementState::snapshot, DEFAULT_HANDLE_LIFETIME);
    }

    DefaultSpeechAuthorizationService(Supplier<ManagementStateSnapshot> stateSupplier,
                                      Duration handleLifetime) {
        if (stateSupplier == null || handleLifetime == null) {
            throw new IllegalArgumentException("authorization service dependencies are required");
        }
        if (handleLifetime.isZero() || handleLifetime.isNegative()) {
            throw new IllegalArgumentException("access handle lifetime must be positive");
        }
        this.stateSupplier = () -> ManagementStateAuthorizationAdapter.project(stateSupplier.get());
        this.handleLifetime = handleLifetime;
    }

    @Override
    public SpeechAccessHandle issueHandle(SpeechActorRef actor, AuthorizationScope scope, Instant now) {
        return issue(actor, scope, false, now);
    }

    @Override
    public SpeechAccessHandle issueOperatorHandle(SpeechActorRef actor, AuthorizationScope scope, Instant now) {
        return issue(actor, scope, true, now);
    }

    @Override
    public SpeechAuthorizationDecision check(SpeechAccessHandle access,
                                             SpeechPermission permission,
                                             Instant now) {
        SpeechAuthorizationDecision handleDecision = validateHandle(access, now);
        if (!handleDecision.allowed()) return handleDecision;
        if (permission == null) {
            return SpeechAuthorizationDecision.deny("PERMISSION_REQUIRED", "Permission is required");
        }
        if (access.operator()) return SpeechAuthorizationDecision.allow();

        OrganizationStateSnapshot state = stateSupplier.get();
        OrganizationStatus organizationStatus = organizationId(access.scope())
                .flatMap(id -> state.content().organizations().stream()
                        .filter(organization -> organization.id().equals(id))
                        .map(Organization::status)
                        .findFirst())
                .orElse(null);
        if (organizationId(access.scope()).isPresent()) {
            if (organizationStatus == null) {
                return SpeechAuthorizationDecision.deny(
                        "ORGANIZATION_UNKNOWN", "Organization does not exist");
            }
            if (organizationStatus == OrganizationStatus.TOMBSTONED) {
                return SpeechAuthorizationDecision.deny(
                        "ORGANIZATION_TOMBSTONED", "Organization is tombstoned");
            }
            if (organizationStatus == OrganizationStatus.ARCHIVED && !allowedWhenArchived(permission)) {
                return SpeechAuthorizationDecision.deny(
                        "ORGANIZATION_ARCHIVED", "Archived organization is read and prepared-play only");
            }
        }

        if (publicWorldObjectIsOperatorOnly(access.scope(), permission)) {
            return SpeechAuthorizationDecision.deny(
                    "PUBLIC_WORLD_OBJECT_OP_ONLY",
                    "Public world object operations require an operator on this server");
        }

        if (publicSpeechAllows(access.scope(), permission)) return SpeechAuthorizationDecision.allow();
        if (publicWorldObjectAllows(access, permission)) return SpeechAuthorizationDecision.allow();
        if (personalOwnerAllows(access, permission)) return SpeechAuthorizationDecision.allow();
        if (organizationRoleAllows(state, access, permission)) return SpeechAuthorizationDecision.allow();
        if (directGrantAllows(state, access, permission, now)) return SpeechAuthorizationDecision.allow();
        return SpeechAuthorizationDecision.deny(
                "PERMISSION_DENIED", "Actor does not have permission for this scope");
    }

    @Override
    public SpeechActorRef actor(SpeechAccessHandle access, Instant now) {
        requireValid(access, now);
        return access.actor();
    }

    @Override
    public AuthorizationScope scope(SpeechAccessHandle access, Instant now) {
        requireValid(access, now);
        return access.scope();
    }

    @Override
    public boolean canCancel(SpeechAccessHandle access, SpeechActorRef submittedBy,
                             AuthorizationScope requestScope, Instant now) {
        if (!validateHandle(access, now).allowed()) return false;
        if (access.operator()) return true;
        if (!access.scope().equals(requestScope)) return false;
        if (access.actor().equals(submittedBy)) return true;
        return check(access, SpeechPermission.PREPARATION_JOB_MANAGE, now).allowed();
    }

    private SpeechAccessHandle issue(SpeechActorRef actor, AuthorizationScope scope,
                                     boolean operator, Instant now) {
        if (actor == null || scope == null || now == null) {
            throw new IllegalArgumentException("actor, scope and issue time are required");
        }
        OrganizationStateSnapshot state = stateSupplier.get();
        if (!operator) {
            Optional<OrganizationId> organizationId = organizationId(scope);
            if (organizationId.isPresent()) {
                OrganizationStatus status = state.content().organizations().stream()
                        .filter(organization -> organization.id().equals(organizationId.get()))
                        .map(Organization::status)
                        .findFirst()
                        .orElseThrow(() -> new SecurityException("ORGANIZATION_UNKNOWN"));
                if (status == OrganizationStatus.TOMBSTONED) {
                    throw new SecurityException("ORGANIZATION_TOMBSTONED");
                }
            }
        }
        long revision = state.revision();
        return new SpeechAccessHandle(issuerId, UUID.randomUUID(), actor, scope,
                operator, now.plus(handleLifetime), revision);
    }

    private SpeechAuthorizationDecision validateHandle(SpeechAccessHandle access, Instant now) {
        if (access == null) {
            return SpeechAuthorizationDecision.deny("ACCESS_HANDLE_REQUIRED", "Access handle is required");
        }
        if (now == null) {
            return SpeechAuthorizationDecision.deny("AUTHORIZATION_TIME_REQUIRED", "Authorization time is required");
        }
        if (!issuerId.equals(access.issuerId()) || access.token() == null) {
            return SpeechAuthorizationDecision.deny("ACCESS_HANDLE_FOREIGN", "Access handle has another issuer");
        }
        if (access.isExpiredAt(now)) {
            return SpeechAuthorizationDecision.deny("ACCESS_HANDLE_EXPIRED", "Access handle has expired");
        }
        return SpeechAuthorizationDecision.allow();
    }

    private void requireValid(SpeechAccessHandle access, Instant now) {
        SpeechAuthorizationDecision decision = validateHandle(access, now);
        if (!decision.allowed()) throw new SecurityException(decision.code() + ": " + decision.message());
    }

    private static boolean publicSpeechAllows(AuthorizationScope scope, SpeechPermission permission) {
        return scope instanceof SpeechAuthorizationScope speech
                && speech.scope().kind() == SpeechScope.Kind.PUBLIC
                && (permission == SpeechPermission.SPEECH_VIEW
                || permission == SpeechPermission.SPEECH_RESOLVE_APPROVED);
    }

    private static boolean personalOwnerAllows(SpeechAccessHandle access, SpeechPermission permission) {
        if (access.actor().type() != SpeechActorType.PLAYER) return false;
        UUID actorId;
        try {
            actorId = UUID.fromString(access.actor().subjectId());
        } catch (IllegalArgumentException e) {
            return false;
        }
        if (access.scope() instanceof WorldObjectAuthorizationScope object) {
            return object.owner().kind() == WorldObjectOwner.Kind.PERSONAL
                    && object.owner().playerId().filter(actorId::equals).isPresent()
                    && permission.name().startsWith("WORLD_OBJECT_");
        }
        if (access.scope() instanceof StaticAudioAuthorizationScope audio) {
            return audio.ownership().kind() == StaticAudioOwnership.Kind.PERSONAL
                    && audio.ownership().playerId().filter(actorId::equals).isPresent()
                    && permission == SpeechPermission.SPEECH_VIEW;
        }
        return false;
    }

    private static boolean publicWorldObjectAllows(
            SpeechAccessHandle access, SpeechPermission permission) {
        return !WorldOwnershipConfig.publicOwnershipRequiresOperator()
                && access.actor().type() == SpeechActorType.PLAYER
                && access.scope() instanceof WorldObjectAuthorizationScope object
                && object.owner().kind() == WorldObjectOwner.Kind.PUBLIC
                && permission.name().startsWith("WORLD_OBJECT_");
    }

    private static boolean publicWorldObjectIsOperatorOnly(
            AuthorizationScope scope, SpeechPermission permission) {
        return WorldOwnershipConfig.publicOwnershipRequiresOperator()
                && scope instanceof WorldObjectAuthorizationScope object
                && object.owner().kind() == WorldObjectOwner.Kind.PUBLIC
                && permission.name().startsWith("WORLD_OBJECT_");
    }

    private static boolean organizationRoleAllows(OrganizationStateSnapshot state,
                                                   SpeechAccessHandle access,
                                                   SpeechPermission permission) {
        if (access.actor().type() != SpeechActorType.PLAYER) return false;
        Optional<OrganizationId> organizationId = organizationId(access.scope());
        if (organizationId.isEmpty()) return false;
        UUID playerId;
        try {
            playerId = UUID.fromString(access.actor().subjectId());
        } catch (IllegalArgumentException e) {
            return false;
        }
        return state.content().memberships().stream()
                .filter(membership -> membership.organizationId().equals(organizationId.get()))
                .filter(membership -> membership.playerId().equals(playerId))
                .anyMatch(membership -> membership.permits(permission));
    }

    private static boolean directGrantAllows(OrganizationStateSnapshot state,
                                             SpeechAccessHandle access,
                                             SpeechPermission permission,
                                             Instant now) {
        return state.content().grants().stream()
                .filter(grant -> grant.actor().equals(access.actor()))
                .filter(grant -> grant.scope().equals(access.scope()))
                .filter(grant -> grant.permissions().contains(permission))
                .anyMatch(grant -> grant.isActiveAt(now));
    }

    private static Optional<OrganizationId> organizationId(AuthorizationScope scope) {
        if (scope instanceof SpeechAuthorizationScope speech) return speech.scope().organizationId();
        if (scope instanceof OrganizationAuthorizationScope organization) {
            return Optional.of(organization.organizationId());
        }
        if (scope instanceof WorldObjectAuthorizationScope object) return object.owner().organizationId();
        if (scope instanceof StaticAudioAuthorizationScope audio) return audio.ownership().organizationId();
        return Optional.empty();
    }

    private static boolean allowedWhenArchived(SpeechPermission permission) {
        return permission == SpeechPermission.SPEECH_VIEW
                || permission == SpeechPermission.SPEECH_RESOLVE_APPROVED
                || permission == SpeechPermission.WORLD_OBJECT_VIEW
                || permission == SpeechPermission.WORLD_OBJECT_TRIGGER;
    }
}
