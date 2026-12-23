package io.github.liquidcatmofu.abs.authorization;

import io.github.liquidcatmofu.abs.config.WorldOwnershipConfig;
import io.github.liquidcatmofu.authorization.api.ScopeKey;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * ABS standard editing policy used when the optional Permissions addon is not installed.
 * It applies one rule set to every entry point and to both initial and commit-time checks.
 */
final class StandardEditingPolicy {
    private StandardEditingPolicy() {}

    static SpeechAuthorizationDecision evaluate(ManagementStateSnapshot snapshot,
                                                SpeechAuthorizationRequest request) {
        if (snapshot == null || request == null || request.actor() == null
                || request.scope() == null || request.now() == null) {
            return deny("AUTHORIZATION_CONTEXT_REQUIRED", "Authorization context is required");
        }
        if (request.permission() == null) {
            return deny("PERMISSION_REQUIRED", "Permission is required");
        }
        ScopeKey key;
        try {
            key = AuthorizationMappings.scope(request.scope());
        } catch (RuntimeException invalid) {
            return deny("SCOPE_UNSUPPORTED", "Scope is not supported");
        }
        if (!supported(key)) {
            return deny("SCOPE_UNSUPPORTED", "Scope is not supported");
        }
        if (isReviewPermission(request.permission())) {
            return deny("REVIEW_WORKFLOW_UNAVAILABLE",
                    "Review workflow is provided by the ABS Permissions addon");
        }
        if (request.operator()) {
            return SpeechAuthorizationDecision.allow();
        }
        Optional<OrganizationId> organizationId = key.organizationId();
        if (organizationId.isPresent()) {
            Organization organization = snapshot.content().organizations().stream()
                    .filter(value -> value.id().equals(organizationId.get()))
                    .findFirst().orElse(null);
            if (organization == null) {
                return deny("ORGANIZATION_UNKNOWN", "Organization does not exist");
            }
            if (organization.status() == OrganizationStatus.TOMBSTONED) {
                return deny("ORGANIZATION_TOMBSTONED", "Organization is tombstoned");
            }
            if (organization.status() == OrganizationStatus.ARCHIVED
                    && !allowedWhenArchived(request.permission())) {
                return deny("ORGANIZATION_ARCHIVED", "Archived organization is read and prepared-play only");
            }
        }
        SpeechActorRef actor = request.actor();
        AuthorizationScope scope = request.scope();
        SpeechPermission permission = request.permission();

        if (scope instanceof SpeechAuthorizationScope speech
                && speech.scope().kind() == SpeechScope.Kind.PUBLIC
                && (permission == SpeechPermission.SPEECH_VIEW
                || permission == SpeechPermission.SPEECH_RESOLVE_APPROVED)) {
            return SpeechAuthorizationDecision.allow();
        }
        if (scope instanceof WorldObjectAuthorizationScope object
                && worldObjectRequiresOperator(object)) {
            return deny("PUBLIC_WORLD_OBJECT_OP_ONLY",
                    "Public world object operations require an operator on this server");
        }
        if (actor.type() != SpeechActorType.PLAYER) {
            return storedGrantAllows(snapshot, actor, scope, permission, request.now())
                    ? SpeechAuthorizationDecision.allow()
                    : deny("PERMISSION_DENIED", "Actor does not have permission for this scope");
        }
        return playerDecision(snapshot, request, key);
    }

    private static SpeechAuthorizationDecision playerDecision(ManagementStateSnapshot snapshot,
                                                               SpeechAuthorizationRequest request,
                                                               ScopeKey key) {
        SpeechActorRef actor = request.actor();
        AuthorizationScope scope = request.scope();
        SpeechPermission permission = request.permission();
        SpeechResourceDescriptor resource = request.resourceOrScope();

        if (scope instanceof WorldObjectAuthorizationScope) {
            if (permission == SpeechPermission.WORLD_OBJECT_VIEW
                    || permission == SpeechPermission.WORLD_OBJECT_TRIGGER) {
                return SpeechAuthorizationDecision.allow();
            }
            if (permission == SpeechPermission.WORLD_OBJECT_TRANSFER) {
                return deny("OWNERSHIP_TRANSFER_REQUIRES_PERMISSIONS_ADDON",
                        "Ownership transfer is provided by the ABS Permissions addon");
            }
            return editingDecision(actor, resource, permission.name().startsWith("WORLD_OBJECT_"));
        }
        if (scope instanceof SpeechAuthorizationScope) {
            if (permission == SpeechPermission.SPEECH_VIEW
                    || permission == SpeechPermission.SPEECH_RESOLVE_APPROVED
                    || permission == SpeechPermission.SPEECH_SYNTHESIZE
                    || permission == SpeechPermission.PREPARATION_JOB_MANAGE
                    || permission == SpeechPermission.PRODUCTION_PACK_MANAGE) {
                return SpeechAuthorizationDecision.allow();
            }
            if (permission == SpeechPermission.PRONUNCIATION_EDIT) {
                return editingDecision(actor, resource, true);
            }
            if (permission == SpeechPermission.MEMBERSHIP_MANAGE
                    || permission == SpeechPermission.ORGANIZATION_MANAGE) {
                return deny("ORGANIZATION_MANAGEMENT_REQUIRES_PERMISSIONS_ADDON",
                        "Organization permission management is provided by the ABS Permissions addon");
            }
            return deny("PERMISSION_DENIED", "Actor does not have permission for this scope");
        }
        if (scope instanceof StaticAudioAuthorizationScope) {
            if (permission == SpeechPermission.SPEECH_VIEW
                    || permission == SpeechPermission.SPEECH_RESOLVE_APPROVED) {
                return SpeechAuthorizationDecision.allow();
            }
            return editingDecision(actor, resource, permission == SpeechPermission.PRONUNCIATION_EDIT
                    || permission.name().startsWith("WORLD_OBJECT_"));
        }
        if (scope instanceof OrganizationAuthorizationScope) {
            if (permission == SpeechPermission.MEMBERSHIP_MANAGE
                    || permission == SpeechPermission.ORGANIZATION_MANAGE) {
                return deny("ORGANIZATION_MANAGEMENT_REQUIRES_PERMISSIONS_ADDON",
                        "Organization permission management is provided by the ABS Permissions addon");
            }
            if (permission == SpeechPermission.WORLD_OBJECT_PLACE) {
                return deny("ORGANIZATION_PLACEMENT_REQUIRES_PERMISSIONS_ADDON",
                        "Organization-owned placement requires the ABS Permissions addon; place as Personal");
            }
            return deny("PERMISSION_DENIED", "Actor does not have permission for this scope");
        }
        return deny("PERMISSION_DENIED", "Actor does not have permission for this scope");
    }

    private static SpeechAuthorizationDecision editingDecision(SpeechActorRef actor,
                                                               SpeechResourceDescriptor resource,
                                                               boolean editing) {
        if (!editing) {
            return deny("PERMISSION_DENIED", "Actor does not have permission for this scope");
        }
        if (resource.newResource()) {
            return SpeechAuthorizationDecision.allow();
        }
        UUID actorId = actorPlayerId(actor);
        if (actorId != null && resource.ownerPlayerId().filter(actorId::equals).isPresent()) {
            return SpeechAuthorizationDecision.allow();
        }
        if (WorldOwnershipConfig.allowEditOthers()) {
            return SpeechAuthorizationDecision.allow();
        }
        if (resource.ownerPlayerId().isEmpty()) {
            return deny("OWNER_UNKNOWN_EDIT_DENIED",
                    "Only operators may edit resources without a proven player owner");
        }
        return deny("OWNER_EDIT_DENIED", "Only the owner or an operator may edit this resource");
    }

    static SpeechResourceDescriptor handleDescriptor(AuthorizationScope scope) {
        if (scope instanceof WorldObjectAuthorizationScope object) {
            Optional<UUID> owner = object.owner().kind() == WorldObjectOwner.Kind.PERSONAL
                    ? object.owner().playerId() : Optional.empty();
            return SpeechResourceDescriptor.existing("world_object",
                    object.objectId().toString(), owner);
        }
        if (scope instanceof StaticAudioAuthorizationScope audio) {
            Optional<UUID> owner = audio.ownership().kind() == StaticAudioOwnership.Kind.PERSONAL
                    ? audio.ownership().playerId() : Optional.empty();
            return SpeechResourceDescriptor.existing("static_audio", "", owner);
        }
        if (scope instanceof SpeechAuthorizationScope) {
            return SpeechResourceDescriptor.newResource("speech_scope", "");
        }
        if (scope instanceof OrganizationAuthorizationScope org) {
            return SpeechResourceDescriptor.newResource("organization_scope", org.organizationId().value());
        }
        return SpeechResourceDescriptor.scopeOnly("global");
    }

    private static boolean storedGrantAllows(ManagementStateSnapshot snapshot, SpeechActorRef actor,
                                             AuthorizationScope scope, SpeechPermission permission,
                                             Instant now) {
        return snapshot.content().grants().stream()
                .anyMatch(grant -> grant.actor().equals(actor)
                        && grant.scope().equals(scope)
                        && grant.permissions().contains(permission)
                        && grant.isActiveAt(now));
    }

    private static boolean worldObjectRequiresOperator(WorldObjectAuthorizationScope object) {
        return WorldOwnershipConfig.publicOwnershipRequiresOperator()
                && object.owner().kind() == WorldObjectOwner.Kind.PUBLIC;
    }

    private static boolean allowedWhenArchived(SpeechPermission permission) {
        return permission == SpeechPermission.SPEECH_VIEW
                || permission == SpeechPermission.SPEECH_RESOLVE_APPROVED
                || permission == SpeechPermission.WORLD_OBJECT_VIEW
                || permission == SpeechPermission.WORLD_OBJECT_TRIGGER;
    }

    private static boolean isReviewPermission(SpeechPermission permission) {
        return permission == SpeechPermission.PRONUNCIATION_REVIEW
                || permission == SpeechPermission.CATALOG_REVIEW;
    }

    private static boolean supported(ScopeKey key) {
        return key != null && switch (key.type()) {
            case "abs:speech", "abs:organization", "abs:static_audio",
                    "abs:world_object", "abs:global" -> true;
            default -> false;
        };
    }

    static UUID actorPlayerId(SpeechActorRef actor) {
        if (actor == null || actor.type() != SpeechActorType.PLAYER) return null;
        try {
            return UUID.fromString(actor.subjectId());
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    private static SpeechAuthorizationDecision deny(String code, String message) {
        return SpeechAuthorizationDecision.deny(code, message);
    }
}
