package io.github.liquidcatmofu.abs.library;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Keeps unknown JSON fields when ABS rewrites static Library entry metadata. */
final class LibraryJson {
    private static final com.google.gson.Gson PRETTY = new GsonBuilder().setPrettyPrinting().create();

    private LibraryJson() {}

    static String preserve(Path target, String encoded) throws IOException {
        if (target == null || Files.notExists(target)) return encoded;
        JsonElement oldElement = JsonParser.parseString(Files.readString(target, StandardCharsets.UTF_8));
        JsonElement newElement = JsonParser.parseString(encoded);
        if (!oldElement.isJsonObject() || !newElement.isJsonObject()) return encoded;
        JsonObject targetObject = newElement.getAsJsonObject();
        for (var entry : oldElement.getAsJsonObject().entrySet()) {
            if (!targetObject.has(entry.getKey())) {
                targetObject.add(entry.getKey(), entry.getValue().deepCopy());
            }
        }
        return PRETTY.toJson(targetObject);
    }
}
