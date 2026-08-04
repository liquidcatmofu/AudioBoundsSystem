package io.github.liquidcatmofu.abs.authorization;

import java.text.Normalizer;
import java.util.regex.Pattern;

public record OrganizationId(String value) {
    private static final Pattern VALID_VALUE = Pattern.compile("[a-z][a-z0-9_-]{1,31}");

    public OrganizationId {
        if (value == null) throw new IllegalArgumentException("organization id is required");
        value = Normalizer.normalize(value.strip(), Normalizer.Form.NFC);
        if (!VALID_VALUE.matcher(value).matches()) {
            throw new IllegalArgumentException("organization id must match " + VALID_VALUE.pattern());
        }
    }

    @Override
    public String toString() {
        return value;
    }
}
