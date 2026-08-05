package io.github.liquidcatmofu.abs.guide;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GuideNavigationResourcesTest {
    private static final String ROOT = "assets/abs/guides/abs/guide/";

    @Test
    void navigationHasARegisteredRootAndResolvableChildren() throws IOException {
        String index = readPage("index.md");
        assertTrue(index.startsWith("---\nnavigation:\n"));
        assertTrue(index.contains("  title: Audio Bounds System\n"));
        assertFalse(frontmatter(index).contains("parent:"));

        for (String page : List.of(
                "getting-started.md",
                "speaker.md",
                "controller.md",
                "dashboard.md",
                "organizations.md",
                "ownership.md",
                "authorization.md",
                "dynamic-speech.md")) {
            String content = readPage(page);
            assertTrue(frontmatter(content).contains("  parent: index.md\n"), page);
        }
    }

    private static String readPage(String name) throws IOException {
        try (InputStream input = GuideNavigationResourcesTest.class.getClassLoader()
                .getResourceAsStream(ROOT + name)) {
            assertNotNull(input, name);
            return new String(input.readAllBytes(), StandardCharsets.UTF_8)
                    .replace("\r\n", "\n");
        }
    }

    private static String frontmatter(String content) {
        int end = content.indexOf("\n---\n", 4);
        assertTrue(end > 0, "frontmatter terminator");
        return content.substring(4, end + 1);
    }
}
