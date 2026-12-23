package io.github.liquidcatmofu.abs.authorization;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Function;

/**
 * Preserves fields unknown to this ABS version when rewriting the management snapshot JSON.
 * Known fields always come from the freshly encoded model, including intentional removals;
 * only unrecognized keys from the previous generation are carried over. Map-valued fields
 * (metadata, details, providerOverrides) are atomic user data and are never merged.
 */
final class JsonPreservation {
    private static final Set<String> SNAPSHOT_KEYS = Set.of(
            "schemaVersion", "revision", "updatedAt", "organizations", "memberships", "grants",
            "ownershipTransfers", "libraryChanges", "catalog", "pronunciationDictionary", "auditEvents");
    private static final Set<String> ORGANIZATION_KEYS = Set.of("id", "displayName", "status");
    private static final Set<String> MEMBERSHIP_KEYS = Set.of("organizationId", "playerId", "roles");
    private static final Set<String> ACTOR_KEYS = Set.of("type", "provider", "subjectId");
    private static final Set<String> OWNER_KEYS = Set.of("kind", "playerId", "organizationId");
    private static final Set<String> SCOPE_KEYS = Set.of("type", "speechKind", "ownerKind", "playerId",
            "organizationId", "owner", "objectId");
    private static final Set<String> GRANT_KEYS = Set.of("grantId", "actor", "scope", "permissions",
            "createdAt", "expiresAt");
    private static final Set<String> TRANSFER_KEYS = Set.of("requestId", "objectId",
            "expectedOwnershipRevision", "source", "target", "initiatedBy", "createdAt", "expiresAt", "status");
    private static final Set<String> AUDIT_KEYS = Set.of("eventId", "occurredAt", "actor", "scope",
            "action", "targetId", "details");
    private static final Set<String> REVIEW_PROVENANCE_KEYS = Set.of("reviewer", "scope", "reviewedAt", "reason");
    private static final Set<String> CATALOG_KEYS = Set.of("schemaVersion", "keyFormatVersion",
            "revision", "updatedAt", "entries");
    private static final Set<String> CATALOG_ENTRY_KEYS = Set.of("keyId", "voiceProfile", "locale",
            "semanticId", "pronunciationRevision", "synthesisProfileRevision", "absAudioAssetId",
            "contentHash", "granularity", "status", "origin", "manualProductionStatus", "createdAt",
            "metadata", "reviewProvenance");
    private static final Set<String> DICTIONARY_KEYS = Set.of("schemaVersion", "revision", "updatedAt", "entries");
    private static final Set<String> PRONUNCIATION_ENTRY_KEYS = Set.of("semanticId", "locale",
            "displayText", "reading", "strategy", "providerNotation", "providerOverrides", "revision",
            "reviewStatus", "reviewProvenance");
    private static final Set<String> LIBRARY_CHANGE_KEYS = Set.of("id", "kind", "before", "initiator",
            "target", "expiresAt", "approvals", "status", "after", "reason");
    private static final Set<String> FOLDER_KEYS = Set.of("id", "displayName", "parentId", "ownerUuid",
            "ownerName", "organizationId", "permissionBits", "revision");

    private JsonPreservation() {}

    static JsonObject merge(JsonObject encoded, JsonObject template) {
        mergeObject(encoded, template, SNAPSHOT_KEYS);
        mergeArray(encoded, template, "organizations", JsonPreservation::fieldId,
                JsonPreservation::mergeOrganization);
        mergeArray(encoded, template, "memberships", JsonPreservation::membershipIdentity,
                JsonPreservation::mergeMembership);
        mergeArray(encoded, template, "grants", object -> field(object, "grantId"),
                JsonPreservation::mergeGrant);
        mergeArray(encoded, template, "ownershipTransfers", object -> field(object, "requestId"),
                JsonPreservation::mergeTransfer);
        mergeArray(encoded, template, "libraryChanges", JsonPreservation::fieldId,
                JsonPreservation::mergeLibraryChange);
        mergeArray(encoded, template, "auditEvents", object -> field(object, "eventId"),
                JsonPreservation::mergeAuditEvent);
        mergeObjectField(encoded, template, "catalog", JsonPreservation::mergeCatalog);
        mergeObjectField(encoded, template, "pronunciationDictionary", JsonPreservation::mergeDictionary);
        return encoded;
    }

    private static void mergeObject(JsonObject encoded, JsonObject template, Set<String> knownKeys) {
        for (var entry : template.entrySet()) {
            if (!knownKeys.contains(entry.getKey()) && !encoded.has(entry.getKey())) {
                encoded.add(entry.getKey(), entry.getValue().deepCopy());
            }
        }
    }

    private static void mergeObjectField(JsonObject encoded, JsonObject template, String field,
                                         BiConsumer<JsonObject, JsonObject> merger) {
        JsonElement encodedValue = encoded.get(field);
        JsonElement templateValue = template.get(field);
        if (encodedValue != null && templateValue != null
                && encodedValue.isJsonObject() && templateValue.isJsonObject()) {
            merger.accept(encodedValue.getAsJsonObject(), templateValue.getAsJsonObject());
        }
    }

    private static void mergeArray(JsonObject encoded, JsonObject template, String field,
                                   Function<JsonObject, String> identity,
                                   BiConsumer<JsonObject, JsonObject> itemMerger) {
        JsonElement encodedValue = encoded.get(field);
        JsonElement templateValue = template.get(field);
        if (encodedValue == null || templateValue == null
                || !encodedValue.isJsonArray() || !templateValue.isJsonArray()) {
            return;
        }
        Map<String, JsonObject> previous = new HashMap<>();
        for (JsonElement item : templateValue.getAsJsonArray()) {
            if (!item.isJsonObject()) continue;
            String key = identity.apply(item.getAsJsonObject());
            if (key != null) previous.putIfAbsent(key, item.getAsJsonObject());
        }
        for (JsonElement item : encodedValue.getAsJsonArray()) {
            if (!item.isJsonObject()) continue;
            JsonObject current = item.getAsJsonObject();
            String key = identity.apply(current);
            JsonObject old = key == null ? null : previous.get(key);
            if (old != null) itemMerger.accept(current, old);
        }
    }

    private static void mergeOrganization(JsonObject encoded, JsonObject template) {
        mergeObject(encoded, template, ORGANIZATION_KEYS);
    }

    private static void mergeMembership(JsonObject encoded, JsonObject template) {
        mergeObject(encoded, template, MEMBERSHIP_KEYS);
    }

    private static void mergeActor(JsonObject encoded, JsonObject template) {
        mergeObject(encoded, template, ACTOR_KEYS);
    }

    private static void mergeOwner(JsonObject encoded, JsonObject template) {
        mergeObject(encoded, template, OWNER_KEYS);
    }

    private static void mergeScope(JsonObject encoded, JsonObject template) {
        mergeObject(encoded, template, SCOPE_KEYS);
        mergeObjectField(encoded, template, "owner", JsonPreservation::mergeOwner);
    }

    private static void mergeGrant(JsonObject encoded, JsonObject template) {
        mergeObject(encoded, template, GRANT_KEYS);
        mergeObjectField(encoded, template, "actor", JsonPreservation::mergeActor);
        mergeObjectField(encoded, template, "scope", JsonPreservation::mergeScope);
    }

    private static void mergeTransfer(JsonObject encoded, JsonObject template) {
        mergeObject(encoded, template, TRANSFER_KEYS);
        mergeObjectField(encoded, template, "source", JsonPreservation::mergeOwner);
        mergeObjectField(encoded, template, "target", JsonPreservation::mergeOwner);
        mergeObjectField(encoded, template, "initiatedBy", JsonPreservation::mergeActor);
    }

    private static void mergeLibraryChange(JsonObject encoded, JsonObject template) {
        mergeObject(encoded, template, LIBRARY_CHANGE_KEYS);
        mergeObjectField(encoded, template, "before", JsonPreservation::mergeFolder);
        mergeObjectField(encoded, template, "after", JsonPreservation::mergeFolder);
    }

    private static void mergeFolder(JsonObject encoded, JsonObject template) {
        mergeObject(encoded, template, FOLDER_KEYS);
    }

    private static void mergeAuditEvent(JsonObject encoded, JsonObject template) {
        mergeObject(encoded, template, AUDIT_KEYS);
        mergeObjectField(encoded, template, "actor", JsonPreservation::mergeActor);
        mergeObjectField(encoded, template, "scope", JsonPreservation::mergeScope);
    }

    private static void mergeReviewProvenance(JsonObject encoded, JsonObject template) {
        mergeObject(encoded, template, REVIEW_PROVENANCE_KEYS);
        mergeObjectField(encoded, template, "reviewer", JsonPreservation::mergeActor);
        mergeObjectField(encoded, template, "scope", JsonPreservation::mergeScope);
    }

    private static void mergeCatalog(JsonObject encoded, JsonObject template) {
        mergeObject(encoded, template, CATALOG_KEYS);
        mergeArray(encoded, template, "entries", object -> field(object, "keyId"),
                JsonPreservation::mergeCatalogEntry);
    }

    private static void mergeCatalogEntry(JsonObject encoded, JsonObject template) {
        mergeObject(encoded, template, CATALOG_ENTRY_KEYS);
        mergeObjectField(encoded, template, "reviewProvenance", JsonPreservation::mergeReviewProvenance);
    }

    private static void mergeDictionary(JsonObject encoded, JsonObject template) {
        mergeObject(encoded, template, DICTIONARY_KEYS);
        mergeArray(encoded, template, "entries", JsonPreservation::pronunciationIdentity,
                JsonPreservation::mergePronunciationEntry);
    }

    private static void mergePronunciationEntry(JsonObject encoded, JsonObject template) {
        mergeObject(encoded, template, PRONUNCIATION_ENTRY_KEYS);
        mergeObjectField(encoded, template, "reviewProvenance", JsonPreservation::mergeReviewProvenance);
    }

    private static String fieldId(JsonObject object) {
        return field(object, "id");
    }

    private static String field(JsonObject object, String name) {
        JsonElement value = object.get(name);
        if (value == null || !value.isJsonPrimitive()) return null;
        JsonPrimitive primitive = value.getAsJsonPrimitive();
        return primitive.isString() || primitive.isNumber() ? primitive.getAsString() : null;
    }

    private static String membershipIdentity(JsonObject object) {
        String organization = field(object, "organizationId");
        String player = field(object, "playerId");
        return organization == null || player == null ? null : organization + "\u0000" + player;
    }

    private static String pronunciationIdentity(JsonObject object) {
        String semanticId = field(object, "semanticId");
        String locale = field(object, "locale");
        return semanticId == null || locale == null ? null : semanticId + "\u0000" + locale;
    }
}
