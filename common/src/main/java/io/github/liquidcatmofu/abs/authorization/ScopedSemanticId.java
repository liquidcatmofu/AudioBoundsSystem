package io.github.liquidcatmofu.abs.authorization;

import java.text.Normalizer;

public record ScopedSemanticId(SpeechScope scope, String localId) {
    private static final String PUBLIC_PREFIX = "public:";
    private static final String ORGANIZATION_PREFIX = "org.";

    public ScopedSemanticId {
        if (scope == null) throw new IllegalArgumentException("speech scope is required");
        localId = normalizeLocalId(localId);
        if (canonicalValue(scope, localId).length() > 1024) {
            throw new IllegalArgumentException("scoped semantic id is too long");
        }
    }

    public static ScopedSemanticId publicId(String localId) {
        return new ScopedSemanticId(SpeechScope.publicScope(), localId);
    }

    public static ScopedSemanticId organization(OrganizationId organizationId, String localId) {
        return new ScopedSemanticId(SpeechScope.organization(organizationId), localId);
    }

    public static ScopedSemanticId parse(String value) {
        if (value == null) throw new IllegalArgumentException("scoped semantic id is required");
        String normalized = Normalizer.normalize(value.strip(), Normalizer.Form.NFC);
        if (normalized.startsWith(PUBLIC_PREFIX)) {
            return publicId(normalized.substring(PUBLIC_PREFIX.length()));
        }
        if (normalized.startsWith(ORGANIZATION_PREFIX)) {
            int separator = normalized.indexOf(':', ORGANIZATION_PREFIX.length());
            if (separator < 0) throw new IllegalArgumentException("organization semantic id has no local id");
            OrganizationId organizationId = new OrganizationId(
                    normalized.substring(ORGANIZATION_PREFIX.length(), separator));
            return organization(organizationId, normalized.substring(separator + 1));
        }
        throw new IllegalArgumentException("semantic id must have a public or organization scope prefix");
    }

    public String value() {
        return canonicalValue(scope, localId);
    }

    @Override
    public String toString() {
        return value();
    }

    private static String normalizeLocalId(String localId) {
        if (localId == null || localId.isBlank()) {
            throw new IllegalArgumentException("local semantic id is required");
        }
        String normalized = Normalizer.normalize(localId.strip(), Normalizer.Form.NFC);
        if (normalized.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("local semantic id contains NUL");
        }
        return normalized;
    }

    private static String canonicalValue(SpeechScope scope, String localId) {
        return switch (scope.kind()) {
            case PUBLIC -> PUBLIC_PREFIX + localId;
            case ORGANIZATION -> ORGANIZATION_PREFIX + scope.organizationId().orElseThrow().value() + ':' + localId;
        };
    }
}
