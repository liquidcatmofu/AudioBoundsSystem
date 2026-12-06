package io.github.liquidcatmofu.abs.authorization;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

import static io.github.liquidcatmofu.abs.authorization.SpeechPermission.*;

public enum OrganizationRole {
    VIEWER(SPEECH_VIEW, SPEECH_RESOLVE_APPROVED, WORLD_OBJECT_VIEW),
    EDITOR(SPEECH_VIEW, SPEECH_RESOLVE_APPROVED, WORLD_OBJECT_VIEW,
            PRONUNCIATION_EDIT, PREPARATION_JOB_MANAGE),
    REVIEWER(SPEECH_VIEW, SPEECH_RESOLVE_APPROVED, WORLD_OBJECT_VIEW,
            PRONUNCIATION_REVIEW, CATALOG_REVIEW),
    OPERATOR(SPEECH_VIEW, SPEECH_RESOLVE_APPROVED, SPEECH_SYNTHESIZE,
            WORLD_OBJECT_VIEW, WORLD_OBJECT_CONFIGURE, WORLD_OBJECT_TRIGGER, WORLD_OBJECT_LINK),
    BUILDER(SPEECH_VIEW, SPEECH_RESOLVE_APPROVED, WORLD_OBJECT_VIEW,
            WORLD_OBJECT_PLACE, WORLD_OBJECT_CONFIGURE, WORLD_OBJECT_BREAK),
    MANAGER(allOrganizationPermissions());

    private final Set<SpeechPermission> permissions;

    OrganizationRole(SpeechPermission... permissions) {
        this.permissions = immutableSet(permissions);
    }

    OrganizationRole(Set<SpeechPermission> permissions) {
        this.permissions = permissions;
    }

    public Set<SpeechPermission> permissions() {
        return permissions;
    }

    public boolean permits(SpeechPermission permission) {
        return permissions.contains(permission);
    }

    private static Set<SpeechPermission> allOrganizationPermissions() {
        return immutableSet(new SpeechPermission[] {
            SPEECH_VIEW, SPEECH_RESOLVE_APPROVED, SPEECH_SYNTHESIZE, PRONUNCIATION_EDIT, PRONUNCIATION_REVIEW, CATALOG_REVIEW, PREPARATION_JOB_MANAGE, PRODUCTION_PACK_MANAGE, WORLD_OBJECT_PLACE, WORLD_OBJECT_VIEW, WORLD_OBJECT_CONFIGURE, WORLD_OBJECT_TRIGGER, WORLD_OBJECT_LINK, WORLD_OBJECT_BREAK, WORLD_OBJECT_TRANSFER, MEMBERSHIP_MANAGE
        });
    }

    private static Set<SpeechPermission> immutableSet(SpeechPermission[] permissions) {
        if (permissions.length == 0) return Set.of();
        return Collections.unmodifiableSet(EnumSet.of(permissions[0], permissions));
    }
}
