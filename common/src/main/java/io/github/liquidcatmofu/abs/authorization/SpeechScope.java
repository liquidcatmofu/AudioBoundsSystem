package io.github.liquidcatmofu.abs.authorization;

import java.util.Optional;

public record SpeechScope(Kind kind, Optional<OrganizationId> organizationId) {
    public enum Kind {
        PUBLIC,
        ORGANIZATION
    }

    public SpeechScope {
        if (kind == null) throw new IllegalArgumentException("speech scope kind is required");
        organizationId = organizationId == null ? Optional.empty() : organizationId;
        if ((kind == Kind.ORGANIZATION) != organizationId.isPresent()) {
            throw new IllegalArgumentException("only organization scope has an organization id");
        }
    }

    public static SpeechScope publicScope() {
        return new SpeechScope(Kind.PUBLIC, Optional.empty());
    }

    public static SpeechScope organization(OrganizationId organizationId) {
        return new SpeechScope(Kind.ORGANIZATION, Optional.of(organizationId));
    }
}
