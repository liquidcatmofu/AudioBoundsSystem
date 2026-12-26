package io.github.liquidcatmofu.abs.authorization;

import io.github.liquidcatmofu.authorization.api.*;
import java.util.*;
import java.util.stream.Collectors;
/** Explicit, lossless ABS compatibility conversions. JSON and commands keep their existing enum spelling. */
public final class AuthorizationMappings {
    private AuthorizationMappings() {}
    public static PermissionId permission(SpeechPermission value) {
        if (value == null) return null;
        return switch (value) {
            case SPEECH_VIEW -> new PermissionId("abs", "speech.view");
            case SPEECH_RESOLVE_APPROVED -> new PermissionId("abs", "speech.resolve_approved");
            case SPEECH_SYNTHESIZE -> new PermissionId("abs", "speech.synthesize");
            case PRONUNCIATION_EDIT -> new PermissionId("abs", "pronunciation.edit");
            case PRONUNCIATION_REVIEW -> new PermissionId("abs", "pronunciation.review");
            case CATALOG_REVIEW -> new PermissionId("abs", "catalog.review");
            case PREPARATION_JOB_MANAGE -> new PermissionId("abs", "preparation_job.manage");
            case PRODUCTION_PACK_MANAGE -> new PermissionId("abs", "production_pack.manage");
            case WORLD_OBJECT_PLACE -> new PermissionId("abs", "world_object.place");
            case WORLD_OBJECT_VIEW -> new PermissionId("abs", "world_object.view");
            case WORLD_OBJECT_CONFIGURE -> new PermissionId("abs", "world_object.configure");
            case WORLD_OBJECT_TRIGGER -> new PermissionId("abs", "world_object.trigger");
            case WORLD_OBJECT_LINK -> new PermissionId("abs", "world_object.link");
            case WORLD_OBJECT_BREAK -> new PermissionId("abs", "world_object.break");
            case WORLD_OBJECT_TRANSFER -> new PermissionId("abs", "world_object.transfer");
            case MEMBERSHIP_MANAGE -> new PermissionId("abs", "membership.manage");
            case ORGANIZATION_MANAGE -> new PermissionId("abs", "organization.manage");
        };
    }
    public static SpeechPermission permission(PermissionId value) {
        return Arrays.stream(SpeechPermission.values()).filter(p -> permission(p).equals(value)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("permission is not persistable by ABS"));
    }
    public static ScopeKey scope(AuthorizationScope value) {
        if (value instanceof SpeechAuthorizationScope s) return new ScopeKey("abs:speech",
                Map.of("kind", s.scope().kind().name()), s.scope().organizationId());
        if (value instanceof OrganizationAuthorizationScope s) return new ScopeKey("abs:organization", Map.of(), Optional.of(s.organizationId()));
        if (value instanceof WorldObjectAuthorizationScope s) return new ScopeKey("abs:world_object",
                Map.of("kind",s.owner().kind().name(), "player", s.owner().playerId().map(UUID::toString).orElse(""),
                        "object", s.objectId().toString()), s.owner().organizationId());
        if (value instanceof StaticAudioAuthorizationScope s) return new ScopeKey("abs:static_audio",
                Map.of("kind",s.ownership().kind().name(), "player",s.ownership().playerId().map(UUID::toString).orElse("")),
                s.ownership().organizationId());
        if (value == GlobalAuthorizationScope.INSTANCE) return new ScopeKey("abs:global", Map.of(), Optional.empty());
        throw new IllegalArgumentException("unsupported authorization scope");
    }
    public static AuthorizationScope scope(ScopeKey key) {
        Map<String,String> fields = key.identity();
        AuthorizationScope value = switch (key.type()) {
            case "abs:speech" -> new SpeechAuthorizationScope(new SpeechScope(SpeechScope.Kind.valueOf(fields.get("kind")), key.organizationId()));
            case "abs:organization" -> new OrganizationAuthorizationScope(key.organizationId().orElseThrow());
            case "abs:static_audio" -> new StaticAudioAuthorizationScope(new StaticAudioOwnership(
                    StaticAudioOwnership.Kind.valueOf(fields.get("kind")), player(fields.get("player")), key.organizationId()));
            case "abs:world_object" -> new WorldObjectAuthorizationScope(new WorldObjectOwner(
                    WorldObjectOwner.Kind.valueOf(fields.get("kind")), player(fields.get("player")), key.organizationId()),
                    new WorldObjectId(UUID.fromString(fields.get("object"))));
            case "abs:global" -> GlobalAuthorizationScope.INSTANCE;
            default -> throw new IllegalArgumentException("unsupported authorization scope");
        };
        if (!scope(value).equals(key)) throw new IllegalArgumentException("noncanonical authorization scope");
        return value;
    }
    private static Optional<UUID> player(String value) {
        return value == null || value.isEmpty() ? Optional.empty() : Optional.of(UUID.fromString(value));
    }
    public static Membership membership(OrganizationMembership value) {
        return new Membership(value.organizationId(), value.playerId(), value.roles().stream().map(Enum::name).collect(Collectors.toUnmodifiableSet()));
    }
    public static OrganizationMembership membership(Membership value) {
        return new OrganizationMembership(value.organizationId(), value.playerId(), value.roles().stream().map(OrganizationRole::valueOf).collect(Collectors.toUnmodifiableSet()));
    }
    public static Grant grant(AuthorizationGrant value) {
        return new Grant(value.grantId(), value.actor(), scope(value.scope()), value.permissions().stream().map(AuthorizationMappings::permission)
                .collect(Collectors.toUnmodifiableSet()), value.createdAt(), value.expiresAt());
    }
    public static AuthorizationGrant grant(Grant value) {
        return new AuthorizationGrant(value.grantId(), value.actor(), scope(value.scope()), value.permissions().stream().map(AuthorizationMappings::permission)
                .collect(Collectors.toUnmodifiableSet()), value.createdAt(), value.expiresAt());
    }
    public static AuthorizationState state(ManagementStateSnapshot value) {
        return new AuthorizationState(value.revision(), content(value.content()));
    }
    public static AuthorizationContent content(ManagementStateContent value) {
        return new AuthorizationContent(value.organizations(), value.memberships().stream().map(AuthorizationMappings::membership).toList(),
                value.grants().stream().map(AuthorizationMappings::grant).toList());
    }
}
