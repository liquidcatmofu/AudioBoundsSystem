package io.github.liquidcatmofu.abs.config;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorldOwnershipConfigTest {
    @TempDir
    Path temporary;

    @AfterEach
    void reset() {
        WorldOwnershipConfig.reset();
    }

    @Test
    void missingConfigCreatesPublicAllowedPersonalDefaults() throws IOException {
        WorldOwnershipConfig.load(temporary);

        assertFalse(WorldOwnershipConfig.publicOwnershipRequiresOperator());
        assertEquals(WorldOwnershipConfig.DefaultPlacementOwner.PERSONAL,
                WorldOwnershipConfig.defaultPlacementOwner());
        String written = Files.readString(temporary.resolve("serverconfig")
                .resolve(WorldOwnershipConfig.FILE_NAME));
        assertTrue(written.contains("public_requires_op = false"));
        assertTrue(written.contains("default_placement_owner = \"PERSONAL\""));
    }

    @Test
    void configuredPublicDefaultAndOperatorGateAreLoaded() throws IOException {
        Path config = temporary.resolve("serverconfig")
                .resolve(WorldOwnershipConfig.FILE_NAME);
        Files.createDirectories(config.getParent());
        Files.writeString(config, """
                [ownership]
                public_requires_op = true
                default_placement_owner = "public"
                """);

        WorldOwnershipConfig.load(temporary);

        assertTrue(WorldOwnershipConfig.publicOwnershipRequiresOperator());
        assertEquals(WorldOwnershipConfig.DefaultPlacementOwner.PUBLIC,
                WorldOwnershipConfig.defaultPlacementOwner());
        assertEquals(WorldOwnershipConfig.DefaultPlacementOwner.PUBLIC,
                WorldOwnershipConfig.effectiveDefaultPlacementOwner(true));
        assertEquals(WorldOwnershipConfig.DefaultPlacementOwner.PERSONAL,
                WorldOwnershipConfig.effectiveDefaultPlacementOwner(false));
    }

    @Test
    void openPublicDefaultAppliesToOperatorsAndOrdinaryPlayers() throws IOException {
        Path config = temporary.resolve("serverconfig")
                .resolve(WorldOwnershipConfig.FILE_NAME);
        Files.createDirectories(config.getParent());
        Files.writeString(config, """
                [ownership]
                public_requires_op = false
                default_placement_owner = "PUBLIC"
                """);

        WorldOwnershipConfig.load(temporary);

        assertEquals(WorldOwnershipConfig.DefaultPlacementOwner.PUBLIC,
                WorldOwnershipConfig.effectiveDefaultPlacementOwner(true));
        assertEquals(WorldOwnershipConfig.DefaultPlacementOwner.PUBLIC,
                WorldOwnershipConfig.effectiveDefaultPlacementOwner(false));
    }

    @Test
    void invalidTypesFallBackAndAreNormalized() throws IOException {
        Path config = temporary.resolve("serverconfig")
                .resolve(WorldOwnershipConfig.FILE_NAME);
        Files.createDirectories(config.getParent());
        Files.writeString(config, """
                [ownership]
                public_requires_op = "yes"
                default_placement_owner = "everybody"
                """);

        WorldOwnershipConfig.load(temporary);

        assertFalse(WorldOwnershipConfig.publicOwnershipRequiresOperator());
        assertEquals(WorldOwnershipConfig.DefaultPlacementOwner.PERSONAL,
                WorldOwnershipConfig.defaultPlacementOwner());
        String normalized = Files.readString(config);
        assertTrue(normalized.contains("public_requires_op = false"));
        assertTrue(normalized.contains("default_placement_owner = \"PERSONAL\""));
        assertTrue(WorldOwnershipConfig.allowEditOthers());
        assertTrue(normalized.contains("allow_edit_others = true"));
    }

    @Test
    void editingAllowEditOthersDefaultsTrueAndLoadsFalse() throws IOException {
        Path config = temporary.resolve("serverconfig")
                .resolve(WorldOwnershipConfig.FILE_NAME);
        Files.createDirectories(config.getParent());
        WorldOwnershipConfig.load(temporary);
        assertTrue(WorldOwnershipConfig.allowEditOthers());
        assertTrue(Files.readString(config).contains("[editing]"));
        assertTrue(Files.readString(config).contains("allow_edit_others = true"));

        Files.writeString(config, "[editing]\nallow_edit_others = false\n");
        WorldOwnershipConfig.load(temporary);
        assertFalse(WorldOwnershipConfig.allowEditOthers());
        String written = Files.readString(config);
        assertTrue(written.contains("allow_edit_others = false"));
        // Existing ownership values remain present and normalized.
        assertTrue(written.contains("[ownership]"));
        assertTrue(written.contains("public_requires_op = false"));
    }
}
