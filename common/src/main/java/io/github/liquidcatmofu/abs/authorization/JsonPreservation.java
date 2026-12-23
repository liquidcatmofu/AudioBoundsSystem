package io.github.liquidcatmofu.abs.authorization;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

/**
 * Preserves fields unknown to this ABS version when rewriting DTO-backed JSON. Known fields
 * always come from the freshly encoded model; unknown fields are copied from the previous
 * generation of the same object/array entry.
 */
final class JsonPreservation {
    private JsonPreservation() {}

    static JsonObject merge(JsonObject encoded, JsonObject template) {
        JsonObject result = encoded.deepCopy();
        for (var entry : template.entrySet()) {
            String key = entry.getKey();
            JsonElement kept = entry.getValue();
            if (!result.has(key)) {
                result.add(key, kept.deepCopy());
            } else {
                result.add(key, mergeElement(result.get(key), kept));
            }
        }
        return result;
    }

    private static JsonElement mergeElement(JsonElement encoded, JsonElement template) {
        if (encoded.isJsonObject() && template.isJsonObject()) {
            return merge(encoded.getAsJsonObject(), template.getAsJsonObject());
        }
        if (encoded.isJsonArray() && template.isJsonArray()) {
            return mergeArray(encoded.getAsJsonArray(), template.getAsJsonArray());
        }
        return encoded.deepCopy();
    }

    private static JsonArray mergeArray(JsonArray encoded, JsonArray template) {
        JsonArray result = new JsonArray();
        for (int index = 0; index < encoded.size(); index++) {
            JsonElement value = encoded.get(index);
            JsonElement match = findMatch(value, template, index);
            result.add(match == null ? value.deepCopy() : mergeElement(value, match));
        }
        return result;
    }

    private static JsonElement findMatch(JsonElement encoded, JsonArray template, int fallbackIndex) {
        String identity = identityKey(encoded);
        if (identity != null) {
            for (JsonElement candidate : template) {
                if (identity.equals(identityKey(candidate))) return candidate;
            }
            return null;
        }
        if (fallbackIndex >= 0 && fallbackIndex < template.size()) {
            JsonElement candidate = template.get(fallbackIndex);
            if (encoded.isJsonObject() && candidate.isJsonObject()) return candidate;
            if (encoded.isJsonArray() && candidate.isJsonArray()) return candidate;
        }
        return null;
    }

    private static String identityKey(JsonElement element) {
        if (!element.isJsonObject()) return null;
        JsonObject object = element.getAsJsonObject();
        for (String field : new String[] {"grantId", "requestId", "eventId", "keyId", "id"}) {
            JsonElement value = object.get(field);
            if (value != null && value.isJsonPrimitive()) {
                JsonPrimitive primitive = value.getAsJsonPrimitive();
                if (primitive.isString() || primitive.isNumber()) {
                    return field + ":" + primitive.getAsString();
                }
            }
        }
        if (object.has("organizationId") && object.has("playerId")
                && object.get("organizationId").isJsonPrimitive() && object.get("playerId").isJsonPrimitive()) {
            return "membership:" + object.get("organizationId").getAsString()
                    + ":" + object.get("playerId").getAsString();
        }
        if (object.has("semanticId") && object.has("locale")
                && object.get("semanticId").isJsonPrimitive() && object.get("locale").isJsonPrimitive()) {
            return "pronunciation:" + object.get("semanticId").getAsString()
                    + ":" + object.get("locale").getAsString();
        }
        return null;
    }
}
