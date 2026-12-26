package io.github.liquidcatmofu.abs.library;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import io.github.liquidcatmofu.abs.authorization.OrganizationId;
import io.github.liquidcatmofu.abs.io.AtomicFiles;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Strict, flat on-disk format. Do not bind missing JSON numbers to Java defaults. */
final class LibraryFolderMetadata {
    private static final int VERSION = 1;
    private static final Gson JSON = new GsonBuilder().serializeNulls().setPrettyPrinting().create();
    private static final Set<String> FIELDS = Set.of("schemaVersion", "id", "displayName", "parentId",
            "ownerUuid", "ownerName", "organizationId", "permissionBits", "revision");

    private LibraryFolderMetadata() {}

    static LibraryFolder read(Path file, String expectedId) throws IOException {
        try (JsonReader in = new JsonReader(Files.newBufferedReader(file, StandardCharsets.UTF_8))) {
            Map<String, String> fields = new HashMap<>();
            Set<String> seen = new java.util.HashSet<>();
            in.beginObject();
            while (in.hasNext()) {
                String key = in.nextName();
                if (key.equals("allowedPlayers")) throw new IOException("Unsupported legacy allowedPlayers");
                if (!seen.add(key)) {
                    throw new IOException("Duplicate folder field: " + key);
                }
                if (!FIELDS.contains(key)) {
                    in.skipValue();
                    continue;
                }
                boolean number = key.equals("schemaVersion") || key.equals("permissionBits") || key.equals("revision");
                if (in.peek() == JsonToken.NULL && (key.equals("parentId") || key.equals("organizationId"))) {
                    in.nextNull();
                    fields.put(key, null);
                } else {
                    if (in.peek() != (number ? JsonToken.NUMBER : JsonToken.STRING)) {
                        throw new IOException("Invalid folder field type: " + key);
                    }
                    fields.put(key, in.nextString());
                }
            }
            in.endObject();
            if (in.peek() != JsonToken.END_DOCUMENT) throw new IOException("Trailing folder data");
            if (!Integer.toString(VERSION).equals(fields.get("schemaVersion"))) {
                throw new IOException("Unsupported or missing static Library schemaVersion");
            }
            if (!fields.keySet().equals(FIELDS) || !expectedId.equals(fields.get("id"))) {
                throw new IOException("Incomplete folder metadata or directory ID mismatch");
            }
            UUID owner = UUID.fromString(fields.get("ownerUuid"));
            if (!owner.toString().equals(fields.get("ownerUuid"))) throw new IOException("Invalid ownerUuid");
            String organization = fields.get("organizationId");
            OrganizationId id = organization == null ? null : new OrganizationId(organization);
            if (id != null && !id.value().equals(organization)) throw new IOException("Invalid organizationId");
            return new LibraryFolder(expectedId, fields.get("displayName"), fields.get("parentId"), owner,
                    fields.get("ownerName"), id, Integer.parseInt(fields.get("permissionBits")),
                    Long.parseLong(fields.get("revision")));
        } catch (IllegalArgumentException | IllegalStateException e) {
            throw new IOException("Invalid static Library metadata for " + expectedId, e);
        }
    }

    static void write(Path file, LibraryFolder folder) throws IOException {
        AtomicFiles.writeString(file, encodePreserving(file, folder), StandardCharsets.UTF_8);
    }

    /** Preserves unknown fields from an existing metadata file when rewriting known fields. */
    static String encodePreserving(Path file, LibraryFolder folder) throws IOException {
        String encoded = encode(folder);
        if (file == null || Files.notExists(file)) return encoded;
        com.google.gson.JsonObject target = com.google.gson.JsonParser.parseString(encoded).getAsJsonObject();
        com.google.gson.JsonObject template = com.google.gson.JsonParser.parseString(
                Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
        for (var entry : template.entrySet()) {
            if (!FIELDS.contains(entry.getKey()) && !target.has(entry.getKey())) {
                target.add(entry.getKey(), entry.getValue().deepCopy());
            }
        }
        return JSON.toJson(target);
    }

    static String encode(LibraryFolder folder) {
        JsonObject json = new JsonObject();
        json.addProperty("schemaVersion", VERSION);
        json.addProperty("id", folder.id());
        json.addProperty("displayName", folder.displayName());
        json.addProperty("parentId", folder.parentId());
        json.addProperty("ownerUuid", folder.ownerUuid().toString());
        json.addProperty("ownerName", folder.ownerName());
        json.addProperty("organizationId", folder.organizationId() == null ? null : folder.organizationId().value());
        json.addProperty("permissionBits", folder.permissionBits());
        json.addProperty("revision", folder.revision());
        return JSON.toJson(json);
    }
}
