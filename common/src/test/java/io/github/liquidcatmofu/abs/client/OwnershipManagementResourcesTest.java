package io.github.liquidcatmofu.abs.client;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OwnershipManagementResourcesTest {
    @Test
    void managementItemHasModelAndLocalizedNames() throws IOException {
        String model = resource("assets/abs/models/item/ownership_management.json");
        assertTrue(model.contains("minecraft:item/generated"));
        assertTrue(model.contains("minecraft:item/writable_book"));

        for (String language : new String[]{"ja_jp", "en_us"}) {
            String translations = resource("assets/abs/lang/" + language + ".json");
            assertTrue(translations.contains("item.abs.ownership_management"));
            assertTrue(translations.contains("tooltip.abs.ownership_management.use"));
            assertTrue(translations.contains("tooltip.abs.ownership_management.shortcut"));
        }
    }

    private static String resource(String path) throws IOException {
        try (InputStream input = OwnershipManagementResourcesTest.class.getClassLoader()
                .getResourceAsStream(path)) {
            assertNotNull(input, path);
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
