package io.github.liquidcatmofu.abs.authorization;

import java.text.Normalizer;

public record Organization(OrganizationId id, String displayName, OrganizationStatus status) {
    public Organization {
        if (id == null) throw new IllegalArgumentException("organization id is required");
        if (displayName == null || displayName.isBlank()) {
            throw new IllegalArgumentException("organization display name is required");
        }
        displayName = Normalizer.normalize(displayName.strip(), Normalizer.Form.NFC);
        if (displayName.length() > 128) {
            throw new IllegalArgumentException("organization display name is too long");
        }
        if (status == null) throw new IllegalArgumentException("organization status is required");
    }
}
