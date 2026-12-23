package io.github.liquidcatmofu.abs.server.web;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import io.github.liquidcatmofu.abs.server.AudioTransferService;
import io.github.liquidcatmofu.abs.authorization.AuthorizationScope;
import io.github.liquidcatmofu.abs.authorization.DefaultSpeechAuthorizationService;
import io.github.liquidcatmofu.abs.authorization.GlobalAuthorizationScope;
import io.github.liquidcatmofu.abs.authorization.ManagementState;
import io.github.liquidcatmofu.abs.authorization.ManagementStateContent;
import io.github.liquidcatmofu.abs.authorization.ManagementStateSnapshot;
import io.github.liquidcatmofu.abs.authorization.OrganizationId;
import io.github.liquidcatmofu.abs.authorization.OrganizationStatus;
import io.github.liquidcatmofu.abs.authorization.ScopedSemanticId;
import io.github.liquidcatmofu.abs.authorization.SpeechAccessHandle;
import io.github.liquidcatmofu.abs.authorization.SpeechActorRef;
import io.github.liquidcatmofu.abs.authorization.SpeechAuditEvent;
import io.github.liquidcatmofu.abs.authorization.SpeechAuthorizationScope;
import io.github.liquidcatmofu.abs.authorization.SpeechAuthorizationService;
import io.github.liquidcatmofu.abs.authorization.SpeechPermission;
import io.github.liquidcatmofu.abs.authorization.SpeechResourceAuthorization;
import io.github.liquidcatmofu.abs.AudioBoundsSystem;
import io.github.liquidcatmofu.abs.authorization.AuthorizationFeatureUnavailableException;
import io.github.liquidcatmofu.abs.authorization.SpeechAuthorizationRequest;
import io.github.liquidcatmofu.abs.authorization.SpeechAuthorizationServiceRegistry;
import io.github.liquidcatmofu.abs.authorization.SpeechResourceDescriptor;
import io.github.liquidcatmofu.abs.authorization.SpeechResourceOwners;
import io.github.liquidcatmofu.abs.authorization.SpeechScope;
import io.github.liquidcatmofu.abs.server.SpeechAudioAssetStore;
import io.github.liquidcatmofu.abs.speech.ManualProductionStatus;
import io.github.liquidcatmofu.abs.speech.PronunciationDictionary;
import io.github.liquidcatmofu.abs.speech.PronunciationDictionarySnapshot;
import io.github.liquidcatmofu.abs.speech.PronunciationEntry;
import io.github.liquidcatmofu.abs.speech.PronunciationStrategy;
import io.github.liquidcatmofu.abs.speech.ReviewStatus;
import io.github.liquidcatmofu.abs.speech.SpeechAssetKey;
import io.github.liquidcatmofu.abs.speech.SpeechAssetOrigin;
import io.github.liquidcatmofu.abs.speech.SpeechAssetStatus;
import io.github.liquidcatmofu.abs.speech.SpeechCatalog;
import io.github.liquidcatmofu.abs.speech.SpeechCatalogEntry;
import io.github.liquidcatmofu.abs.speech.SpeechCatalogSnapshot;
import io.github.liquidcatmofu.abs.speech.SpeechGranularity;
import io.github.liquidcatmofu.abs.speech.SpeechManagementConflict;
import io.github.liquidcatmofu.abs.speech.SpeechMutationContext;
import io.github.liquidcatmofu.abs.speech.SpeechMutationGuard;
import io.github.liquidcatmofu.abs.speech.SpeechResourceNotFoundException;
import io.github.liquidcatmofu.abs.speech.VoiceProfileId;
import net.minecraft.server.MinecraftServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;

/** Authenticated, scope- and operation-filtered Catalog and pronunciation management API. */
public final class SpeechAdminApiHandler implements HttpHandler {
    private static final Gson GSON = new GsonBuilder().create();
    private static final String ROOT = "/api/speech";
    private static final Set<String> UNTRUSTED_KEYS = Set.of(
            "actor", "actortype", "operator", "isoperator", "reviewer", "reviewertype",
            "reviewedat", "reviewprovenance", "provenance", "playerid", "subjectid",
            "session", "sessiontoken", "token");
    private final Function<UUID, Optional<Boolean>> operatorLookup;
    private final SpeechAuthorizationService authorization;
    private final Clock clock;

    public SpeechAdminApiHandler(MinecraftServer server) {
        this(playerUuid -> {
            var player = server.getPlayerList().getPlayer(playerUuid);
            if (player == null) return Optional.empty();
            return Optional.of(server.getPlayerList().isOp(player.getGameProfile()));
        }, SpeechAuthorizationServiceRegistry.get().orElseGet(DefaultSpeechAuthorizationService::new),
                Clock.systemUTC());
    }

    SpeechAdminApiHandler(Predicate<UUID> isOperator) {
        this(playerId -> Optional.of(isOperator.test(playerId)),
                SpeechAuthorizationServiceRegistry.currentOrStandard(), Clock.systemUTC());
    }

    SpeechAdminApiHandler(Predicate<UUID> isOperator, Clock clock) {
        this(playerId -> Optional.of(isOperator.test(playerId)),
                SpeechAuthorizationServiceRegistry.currentOrStandard(), clock);
    }

    SpeechAdminApiHandler(Function<UUID, Optional<Boolean>> operatorLookup, Clock clock) {
        this(operatorLookup, SpeechAuthorizationServiceRegistry.currentOrStandard(), clock);
    }

    SpeechAdminApiHandler(Function<UUID, Optional<Boolean>> operatorLookup,
                          SpeechAuthorizationService authorization, Clock clock) {
        if (operatorLookup == null || authorization == null || clock == null) {
            throw new IllegalArgumentException("speech admin dependencies are required");
        }
        this.operatorLookup = operatorLookup;
        this.authorization = authorization;
        this.clock = clock;
    }

    private static final class UnauthorizedException extends RuntimeException {}

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        UUID token = WebAuthHelper.extractSessionToken(exchange).orElse(null);
        if (token == null) {
            WebAuthHelper.sendError(exchange, 401, "Unauthorized");
            return;
        }
        UUID playerId = WebSessionStore.getPlayerUuid(token).orElse(null);
        if (playerId == null) {
            WebAuthHelper.sendError(exchange, 401, "Unauthorized");
            return;
        }
        if (!WebAuthHelper.validateMutationHeader(exchange)) return;
        try {
            rejectUntrustedQuery(exchange);
            Admin admin = currentAdmin(token, playerId);
            String method = exchange.getRequestMethod();
            String path = exchange.getRequestURI().getPath();
            if (path.equals(ROOT + "/access") && "GET".equals(method)) {
                sendAccess(exchange, admin);
            } else if (path.equals(ROOT + "/catalog") && "GET".equals(method)) {
                sendCatalog(exchange, admin, queryParameter(exchange, "q"));
            } else if (path.equals(ROOT + "/catalog/search") && "GET".equals(method)) {
                sendCatalog(exchange, admin, requiredQuery(exchange, "q"));
            } else if ("GET".equals(method) && (path.equals(ROOT + "/catalog/providers")
                    || path.equals(ROOT + "/pronunciations/providers"))) {
                sendProviders(exchange, admin);
            } else if (path.equals(ROOT + "/catalog") && "POST".equals(method)) {
                registerCatalog(exchange, admin, readRequestJson(exchange));
            } else if ("GET".equals(method) && path.startsWith(ROOT + "/catalog/")
                    && path.endsWith("/preview")) {
                sendCatalogPreview(exchange, admin, catalogKey(path, "/preview"));
            } else if ("GET".equals(method) && path.startsWith(ROOT + "/catalog/")
                    && path.endsWith("/history")) {
                sendCatalogHistory(exchange, admin, catalogKey(path, "/history"));
            } else if ("GET".equals(method) && path.startsWith(ROOT + "/catalog/")
                    && !path.substring((ROOT + "/catalog/").length()).contains("/")) {
                sendCatalogEntry(exchange, admin,
                        validatePersistenceId(path.substring((ROOT + "/catalog/").length())));
            } else if (("PATCH".equals(method) || "POST".equals(method))
                    && path.startsWith(ROOT + "/catalog/") && path.endsWith("/approve")) {
                reviewCatalog(exchange, admin, catalogKey(path, "/approve"),
                        withDefaultStatus(readRequestJson(exchange), SpeechAssetStatus.APPROVED), false);
            } else if (("PATCH".equals(method) || "POST".equals(method))
                    && path.startsWith(ROOT + "/catalog/") && path.endsWith("/reject")) {
                reviewCatalog(exchange, admin, catalogKey(path, "/reject"),
                        withDefaultStatus(readRequestJson(exchange), SpeechAssetStatus.REJECTED), false);
            } else if (("PATCH".equals(method) || "POST".equals(method))
                    && path.startsWith(ROOT + "/catalog/") && path.endsWith("/review")) {
                reviewCatalog(exchange, admin, catalogKey(path, "/review"),
                        readRequestJson(exchange), true);
            } else if ("PATCH".equals(method) && path.startsWith(ROOT + "/catalog/")
                    && !path.substring((ROOT + "/catalog/").length()).contains("/")) {
                reviewCatalog(exchange, admin,
                        validatePersistenceId(path.substring((ROOT + "/catalog/").length())),
                        readRequestJson(exchange), false);
            } else if (path.equals(ROOT + "/pronunciations") && "GET".equals(method)) {
                sendPronunciations(exchange, admin, queryParameter(exchange, "q"));
            } else if (path.equals(ROOT + "/pronunciations/search") && "GET".equals(method)) {
                sendPronunciations(exchange, admin, requiredQuery(exchange, "q"));
            } else if (path.equals(ROOT + "/pronunciations") && "POST".equals(method)) {
                editPronunciation(exchange, admin, readRequestJson(exchange), false);
            } else if (path.equals(ROOT + "/pronunciations") && "PATCH".equals(method)) {
                editPronunciation(exchange, admin, readRequestJson(exchange), true);
            } else if (path.equals(ROOT + "/pronunciations/submit") && "POST".equals(method)) {
                submitPronunciation(exchange, admin, readRequestJson(exchange));
            } else if (path.equals(ROOT + "/pronunciations/review") && "POST".equals(method)) {
                reviewPronunciation(exchange, admin, readRequestJson(exchange));
            } else if ((path.equals(ROOT + "/pronunciations/detail") || path.equals(ROOT + "/pronunciations/item"))
                    && "GET".equals(method)) {
                sendPronunciationDetail(exchange, admin, exchange);
            } else if (path.equals(ROOT + "/pronunciations/history") && "GET".equals(method)) {
                sendPronunciationHistory(exchange, admin, exchange);
            } else if ("GET".equals(method) && path.startsWith(ROOT + "/pronunciations/")) {
                sendPronunciationPath(exchange, admin, path);
            } else if (path.equals(ROOT + "/legacy/pronunciations")
                    && ("POST".equals(method) || "PATCH".equals(method))) {
                recoverLegacyPronunciation(exchange, admin, readRequestJson(exchange));
            } else if ("PATCH".equals(method) && path.startsWith(ROOT + "/legacy/catalog/")) {
                recoverLegacyCatalog(exchange, admin,
                        validatePersistenceId(path.substring((ROOT + "/legacy/catalog/").length())),
                        readRequestJson(exchange));
            } else if ((path.equals(ROOT + "/providers") || path.equals(ROOT + "/provider-info"))
                    && "GET".equals(method)) {
                sendProviders(exchange, admin);
            } else if (path.equals(ROOT + "/history") && "GET".equals(method)) {
                sendUnifiedHistory(exchange, admin, exchange);
            } else {
                WebAuthHelper.sendError(exchange, 404, "Not Found");
            }
        } catch (UnauthorizedException e) {
            WebAuthHelper.sendError(exchange, 401, "Unauthorized");
        } catch (RequestBodyReader.PayloadTooLargeException e) {
            WebAuthHelper.sendError(exchange, 413, "Request body too large");
        } catch (SpeechResourceNotFoundException e) {
            WebAuthHelper.sendError(exchange, 404, "Not Found");
        } catch (AuthorizationFeatureUnavailableException e) {
            WebAuthHelper.sendFeatureError(exchange, e);
        } catch (SpeechManagementConflict e) {
            WebAuthHelper.sendError(exchange, 409, "Resource changed or transition invalid");
        } catch (SecurityException e) {
            WebAuthHelper.sendError(exchange, 403, "Forbidden");
        } catch (IllegalArgumentException e) {
            WebAuthHelper.sendError(exchange, 400, safeMessage(e));
        }
    }

    private final class Admin {
        private final UUID playerId;
        private final UUID sessionToken;
        private final SpeechActorRef actor;
        private final boolean operator;
        private final Instant now;
        private final ManagementStateSnapshot snapshot;
        private final Map<SpeechScope, Optional<SpeechAccessHandle>> accessByScope = new HashMap<>();

        private Admin(UUID playerId, UUID sessionToken, SpeechActorRef actor, boolean operator,
                      Instant now, ManagementStateSnapshot snapshot) {
            this.playerId = playerId;
            this.sessionToken = sessionToken;
            this.actor = actor;
            this.operator = operator;
            this.now = now;
            this.snapshot = snapshot;
        }

        ManagementStateContent content() { return snapshot.content(); }
        SpeechCatalogSnapshot catalog() { return snapshot.content().catalog(); }
        PronunciationDictionarySnapshot pronunciations() { return snapshot.content().pronunciationDictionary(); }
        private Map<String, String> catalogEvents;

        String generation(SpeechCatalogEntry entry) {
            if (catalogEvents == null) {
                catalogEvents = new java.util.HashMap<>();
                for (var event : auditEvents()) {
                    if (event.action().startsWith("catalog.")) {
                        catalogEvents.put(event.targetId(), event.eventId().toString());
                    }
                }
            }
            return SpeechCatalog.reviewGeneration(entry, catalogEvents.getOrDefault(entry.persistenceId(), ""));
        }

        List<SpeechAuditEvent> auditEvents() { return snapshot.auditEvents(); }
        SpeechActorRef actor() { return actor; }
        boolean operator() { return operator; }
        Instant now() { return now; }

        boolean permitted(SpeechScope scope, SpeechPermission permission) {
            return permitted(scope, permission, SpeechResourceDescriptor.newResource("speech_scope", ""));
        }

        boolean permitted(SpeechScope scope, SpeechPermission permission,
                          SpeechResourceDescriptor resource) {
            if (scope == null) return false;
            Optional<SpeechAccessHandle> access = accessByScope.computeIfAbsent(scope, this::issueAccess);
            if (access.isEmpty()) return false;
            try {
                return authorization.evaluate(snapshot, new SpeechAuthorizationRequest(
                        actor, operator, SpeechResourceAuthorization.speechScope(scope),
                        permission, now, resource)).allowed();
            } catch (RuntimeException failure) {
                AudioBoundsSystem.LOGGER.error(
                        "ABS: speech admin authorization evaluation failed; denying operation", failure);
                return false;
            }
        }

        private Optional<SpeechAccessHandle> issueAccess(SpeechScope scope) {
            try {
                SpeechAccessHandle handle = operator
                        ? authorization.issueOperatorHandle(actor,
                                SpeechResourceAuthorization.speechScope(scope), now)
                        : authorization.issueHandle(actor,
                                SpeechResourceAuthorization.speechScope(scope), now);
                return Optional.of(handle);
            } catch (SecurityException unavailable) {
                return Optional.empty();
            }
        }
    }

    private Admin currentAdmin(UUID token, UUID playerId) {
        UUID current = WebSessionStore.getPlayerUuid(token).orElse(null);
        if (current == null || !current.equals(playerId)) throw new UnauthorizedException();
        Optional<Boolean> operator = operatorLookup.apply(playerId);
        if (operator == null || operator.isEmpty()) throw new UnauthorizedException();
        SpeechActorRef actor = SpeechActorRef.player(playerId);
        return new Admin(playerId, token, actor, operator.get(), Instant.now(clock),
                ManagementState.snapshot());
    }

    private Admin admit(Admin initial) {
        return currentAdmin(initial.sessionToken, initial.playerId);
    }

    private SpeechMutationGuard guard(Admin admin) {
        UUID token = admin.sessionToken;
        UUID playerId = admin.playerId;
        return () -> {
            UUID current = WebSessionStore.getPlayerUuid(token).orElse(null);
            if (current == null || !current.equals(playerId)) throw new UnauthorizedException();
            Optional<Boolean> operator = operatorLookup.apply(playerId);
            if (operator == null || operator.isEmpty()) throw new UnauthorizedException();
            return new SpeechMutationContext(SpeechActorRef.player(playerId), operator.get(),
                    Instant.now(clock));
        };
    }

    private static final class StoredScope {
        final Optional<SpeechScope> scope;
        final boolean legacy;
        final OrganizationStatus organizationStatus;
        StoredScope(Optional<SpeechScope> scope, boolean legacy, OrganizationStatus organizationStatus) {
            this.scope = scope;
            this.legacy = legacy;
            this.organizationStatus = organizationStatus;
        }
        boolean known() { return !legacy && scope.isPresent(); }
        boolean visibleForApprovedRead() {
            if (legacy || scope.isEmpty()) return false;
            return scope.get().kind() == SpeechScope.Kind.PUBLIC
                    || organizationStatus == OrganizationStatus.ACTIVE
                    || organizationStatus == OrganizationStatus.ARCHIVED;
        }
        boolean active() {
            return (!legacy && scope.filter(s -> s.kind() == SpeechScope.Kind.PUBLIC).isPresent())
                    || organizationStatus == OrganizationStatus.ACTIVE;
        }
    }

    private static StoredScope storedScope(ManagementStateContent content, String semanticId) {
        if (SpeechResourceAuthorization.isLegacyUnscoped(semanticId)) {
            return new StoredScope(Optional.empty(), true, null);
        }
        try {
            ScopedSemanticId id = SpeechResourceAuthorization.requireScoped(semanticId);
            SpeechScope scope = id.scope();
            OrganizationStatus status = scope.kind() == SpeechScope.Kind.ORGANIZATION
                    ? SpeechResourceAuthorization.status(content, scope) : null;
            return new StoredScope(Optional.of(scope), false, status);
        } catch (IllegalArgumentException malformed) {
            return new StoredScope(Optional.empty(), true, null);
        }
    }

    private static boolean canViewCatalogEntry(Admin admin, SpeechCatalogEntry entry) {
        StoredScope stored = storedScope(admin.content(), entry.key().semanticId());
        if (stored.legacy) return admin.operator();
        if (!stored.known() || !stored.visibleForApprovedRead()) return false;
        SpeechScope scope = stored.scope.get();
        if (entry.status().isUsable(SpeechAuthorizationServiceRegistry.detailedAuthorization())) {
            return admin.permitted(scope, SpeechPermission.SPEECH_VIEW);
        }
        if (stored.organizationStatus == OrganizationStatus.ARCHIVED
                || stored.organizationStatus == OrganizationStatus.TOMBSTONED) return false;
        if (!stored.active()) return false;
        return admin.operator() || admin.permitted(scope, SpeechPermission.CATALOG_REVIEW);
    }

    private static boolean canViewPronunciationEntry(Admin admin, PronunciationEntry entry) {
        StoredScope stored = storedScope(admin.content(), entry.semanticId());
        if (stored.legacy) return admin.operator();
        if (!stored.known() || !stored.visibleForApprovedRead()) return false;
        SpeechScope scope = stored.scope.get();
        if (entry.reviewStatus() == ReviewStatus.APPROVED) {
            return admin.permitted(scope, SpeechPermission.SPEECH_VIEW);
        }
        if (stored.organizationStatus == OrganizationStatus.ARCHIVED
                || stored.organizationStatus == OrganizationStatus.TOMBSTONED) return false;
        if (!stored.active()) return false;
        return admin.operator()
                || admin.permitted(scope, SpeechPermission.PRONUNCIATION_REVIEW)
                || admin.permitted(scope, SpeechPermission.PRONUNCIATION_EDIT);
    }

    private static boolean canSeeCatalogProvenance(Admin admin, SpeechCatalogEntry entry) {
        StoredScope stored = storedScope(admin.content(), entry.key().semanticId());
        if (stored.scope.isEmpty()) return admin.operator();
        return admin.operator() || admin.permitted(stored.scope.get(), SpeechPermission.CATALOG_REVIEW);
    }

    private static boolean canSeePronunciationProvenance(Admin admin, PronunciationEntry entry) {
        StoredScope stored = storedScope(admin.content(), entry.semanticId());
        if (stored.scope.isEmpty()) return admin.operator();
        return admin.operator() || admin.permitted(stored.scope.get(), SpeechPermission.PRONUNCIATION_REVIEW);
    }

    private static boolean canPreviewCatalogEntry(Admin admin, SpeechCatalogEntry entry) {
        if (entry.status().isUsable(SpeechAuthorizationServiceRegistry.detailedAuthorization())) {
            return canViewCatalogEntry(admin, entry);
        }
        if (!SpeechAuthorizationServiceRegistry.capabilities().reviewWorkflow()) return false;
        StoredScope stored = storedScope(admin.content(), entry.key().semanticId());
        if (stored.legacy) return admin.operator();
        if (!stored.known() || !stored.active()) return false;
        return admin.operator() || admin.permitted(stored.scope.get(), SpeechPermission.CATALOG_REVIEW);
    }

    private static boolean canReviewCatalogEntry(Admin admin, SpeechCatalogEntry entry) {
        if (!SpeechAuthorizationServiceRegistry.capabilities().reviewWorkflow()) return false;
        if (entry == null || entry.status() != SpeechAssetStatus.NEEDS_REVIEW) return false;
        StoredScope stored = storedScope(admin.content(), entry.key().semanticId());
        if (stored.legacy || !stored.known() || !stored.active()) return false;
        return admin.operator() || admin.permitted(stored.scope.get(), SpeechPermission.CATALOG_REVIEW);
    }

    private static boolean canEditPronunciationEntry(Admin admin, PronunciationEntry entry) {
        StoredScope stored = storedScope(admin.content(), entry.semanticId());
        if (stored.legacy || !stored.known() || !stored.active()) return false;
        SpeechResourceDescriptor descriptor = SpeechResourceDescriptor.existing("pronunciation",
                entry.semanticId(), SpeechResourceOwners.pronunciationRegistrant(
                        admin.snapshot, entry.semanticId(), entry.locale()));
        return admin.permitted(stored.scope.get(), SpeechPermission.PRONUNCIATION_EDIT, descriptor);
    }

    private static boolean canReviewPronunciationEntry(Admin admin, PronunciationEntry entry) {
        if (!SpeechAuthorizationServiceRegistry.capabilities().reviewWorkflow()) return false;
        if (entry == null || entry.reviewStatus() != ReviewStatus.NEEDS_REVIEW) return false;
        StoredScope stored = storedScope(admin.content(), entry.semanticId());
        if (stored.legacy || !stored.known() || !stored.active()) return false;
        return admin.operator()
                || admin.permitted(stored.scope.get(), SpeechPermission.PRONUNCIATION_REVIEW);
    }

    private static boolean canReadHistory(Admin admin, StoredScope stored, SpeechPermission review) {
        if (!SpeechAuthorizationServiceRegistry.capabilities().reviewWorkflow()) return false;
        if (stored.legacy) return admin.operator();
        if (!stored.known()) return admin.operator();
        SpeechScope scope = stored.scope.get();
        if (stored.organizationStatus == OrganizationStatus.TOMBSTONED
                || stored.organizationStatus == OrganizationStatus.ARCHIVED) return admin.operator();
        if (!stored.active()) return admin.operator();
        return admin.operator() || admin.permitted(scope, review);
    }

    private static void sendAccess(HttpExchange exchange, Admin admin) throws IOException {
        JsonObject response = new JsonObject();
        response.addProperty("schemaVersion", 1);
        JsonArray scopes = new JsonArray();
        addAccessScope(scopes, admin, SpeechScope.publicScope(), "Public", OrganizationStatus.ACTIVE);
        admin.content().organizations().stream()
                .filter(org -> org.status() != OrganizationStatus.TOMBSTONED)
                .sorted(java.util.Comparator.comparing(org -> org.id().value()))
                .forEach(org -> addAccessScope(scopes, admin,
                        SpeechScope.organization(org.id()), org.displayName(), org.status()));
        response.add("scopes", scopes);
        WebAuthHelper.sendJson(exchange, 200, GSON.toJson(response));
    }

    private static void addAccessScope(JsonArray scopes, Admin admin, SpeechScope scope,
                                       String label, OrganizationStatus status) {
        boolean active = scope.kind() == SpeechScope.Kind.PUBLIC
                || status == OrganizationStatus.ACTIVE;
        boolean approvedReadLifecycle = scope.kind() == SpeechScope.Kind.PUBLIC
                || status == OrganizationStatus.ACTIVE
                || status == OrganizationStatus.ARCHIVED;
        if (!approvedReadLifecycle) return;
        boolean canView = admin.permitted(scope, SpeechPermission.SPEECH_VIEW);
        boolean canEditPronunciations = active
                && admin.permitted(scope, SpeechPermission.PRONUNCIATION_EDIT);
        boolean canReviewPronunciations = active
                && admin.permitted(scope, SpeechPermission.PRONUNCIATION_REVIEW);
        boolean canReviewCatalog = active
                && admin.permitted(scope, SpeechPermission.CATALOG_REVIEW);
        if (!canView && !canEditPronunciations && !canReviewPronunciations && !canReviewCatalog) {
            return;
        }
        JsonObject json = new JsonObject();
        json.addProperty("scope", scope.kind() == SpeechScope.Kind.PUBLIC
                ? "public" : "org." + scope.organizationId().orElseThrow().value());
        json.addProperty("kind", scope.kind().name());
        if (scope.kind() == SpeechScope.Kind.ORGANIZATION) {
            json.addProperty("organizationId", scope.organizationId().orElseThrow().value());
        }
        json.addProperty("label", label);
        json.addProperty("status", status == null ? "ACTIVE" : status.name());
        json.addProperty("canView", canView);
        json.addProperty("canEditPronunciations", canEditPronunciations);
        json.addProperty("canReviewPronunciations", canReviewPronunciations);
        json.addProperty("canReviewCatalog", canReviewCatalog);
        scopes.add(json);
    }

    private static void sendCatalog(HttpExchange exchange, Admin admin, String query) throws IOException {
        SpeechCatalogSnapshot snapshot = admin.catalog();
        Optional<SpeechScope> scopeFilter = optionalQueryScope(exchange);
        JsonObject response = new JsonObject();
        response.addProperty("schemaVersion", snapshot.schemaVersion());
        response.addProperty("keyFormatVersion", snapshot.keyFormatVersion());
        if (admin.operator()) {
            response.addProperty("revision", snapshot.revision());
            response.addProperty("updatedAt", snapshot.updatedAt().toString());
        }
        JsonArray entries = new JsonArray();
        for (SpeechCatalogEntry entry : snapshot.entries()) {
            if (!canViewCatalogEntry(admin, entry)) continue;
            if (!matchesScopeFilter(admin.content(), entry.key().semanticId(), scopeFilter)) continue;
            if (!matchesCatalog(entry, query)) continue;
            entries.add(catalogEntryJson(admin, entry, canSeeCatalogProvenance(admin, entry)));
        }
        response.add("entries", entries);
        WebAuthHelper.sendJson(exchange, 200, GSON.toJson(response));
    }

    private static void sendCatalogEntry(HttpExchange exchange, Admin admin, String keyId) throws IOException {
        SpeechCatalogEntry entry = admin.catalog().findByPersistenceId(keyId).orElse(null);
        if (entry == null || !canViewCatalogEntry(admin, entry)
                || !matchesScopeFilter(admin.content(), entry.key().semanticId(), optionalQueryScope(exchange))) {
            WebAuthHelper.sendError(exchange, 404, "Not Found");
            return;
        }
        WebAuthHelper.sendJson(exchange, 200, GSON.toJson(catalogEntryJson(admin, entry,
                canSeeCatalogProvenance(admin, entry))));
    }

    private void sendCatalogPreview(HttpExchange exchange, Admin admin, String keyId) throws IOException {
        SpeechCatalogEntry entry = admin.catalog().findByPersistenceId(keyId).orElse(null);
        if (entry == null || !canPreviewCatalogEntry(admin, entry)
                || !matchesScopeFilter(admin.content(), entry.key().semanticId(), optionalQueryScope(exchange))) {
            WebAuthHelper.sendError(exchange, 404, "Not Found");
            return;
        }
        var asset = SpeechAudioAssetStore.resolve(entry.absAudioAssetId()).orElse(null);
        if (asset == null) {
            WebAuthHelper.sendError(exchange, 404, "Catalog audio asset is unavailable");
            return;
        }
        byte[] bytes;
        try {
            bytes = AudioTransferService.readAudio(asset, entry.contentHash());
        } catch (IOException unavailable) {
            WebAuthHelper.sendError(exchange, 404, "Not Found");
            return;
        }
        Admin fresh;
        try {
            fresh = admit(admin);
        } catch (UnauthorizedException unavailable) {
            WebAuthHelper.sendError(exchange, 404, "Not Found");
            return;
        }
        SpeechCatalogEntry current = fresh.catalog().findByPersistenceId(keyId).orElse(null);
        if (current == null || !current.key().equals(entry.key())
                || !current.absAudioAssetId().equals(entry.absAudioAssetId())
                || !current.contentHash().equals(entry.contentHash())
                || !canPreviewCatalogEntry(fresh, current)
                || !matchesScopeFilter(fresh.content(), current.key().semanticId(),
                        optionalQueryScope(exchange))) {
            WebAuthHelper.sendError(exchange, 404, "Not Found");
            return;
        }
        exchange.getResponseHeaders().set("Content-Type", "audio/ogg");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.sendResponseHeaders(200, bytes.length);
        try (OutputStream output = exchange.getResponseBody()) {
            output.write(bytes);
        }
    }

    private static void sendCatalogHistory(HttpExchange exchange, Admin admin, String keyId) throws IOException {
        SpeechCatalogEntry entry = admin.catalog().findByPersistenceId(keyId).orElse(null);
        if (entry == null) {
            WebAuthHelper.sendError(exchange, 404, "Not Found");
            return;
        }
        StoredScope stored = storedScope(admin.content(), entry.key().semanticId());
        if (!canReadHistory(admin, stored, SpeechPermission.CATALOG_REVIEW)
                || !matchesScopeFilter(admin.content(), entry.key().semanticId(), optionalQueryScope(exchange))) {
            WebAuthHelper.sendError(exchange, 404, "Not Found");
            return;
        }
        List<SpeechAuditEvent> events = admin.auditEvents().stream()
                .filter(event -> event.action().startsWith("catalog.") && event.targetId().equals(keyId))
                .filter(event -> admin.operator() || event.scope().equals(new SpeechAuthorizationScope(stored.scope.orElseThrow())))
                .toList();
        sendHistory(exchange, events);
    }

    private static void sendPronunciations(HttpExchange exchange, Admin admin, String query) throws IOException {
        PronunciationDictionarySnapshot snapshot = admin.pronunciations();
        Optional<SpeechScope> scopeFilter = optionalQueryScope(exchange);
        JsonObject response = new JsonObject();
        response.addProperty("schemaVersion", snapshot.schemaVersion());
        if (admin.operator()) {
            response.addProperty("revision", snapshot.revision());
            response.addProperty("updatedAt", snapshot.updatedAt().toString());
        }
        JsonArray entries = new JsonArray();
        for (PronunciationEntry entry : snapshot.entries()) {
            if (!canViewPronunciationEntry(admin, entry)) continue;
            if (!matchesScopeFilter(admin.content(), entry.semanticId(), scopeFilter)) continue;
            if (!matchesPronunciation(entry, query)) continue;
            entries.add(pronunciationJson(admin, entry, canSeePronunciationProvenance(admin, entry)));
        }
        response.add("entries", entries);
        WebAuthHelper.sendJson(exchange, 200, GSON.toJson(response));
    }

    private static void sendPronunciationDetail(HttpExchange exchange, Admin admin, HttpExchange raw)
            throws IOException {
        sendPronunciationDetailFor(exchange, admin, requiredQuery(raw, "semanticId"),
                requiredQuery(raw, "locale"));
    }

    private static void sendPronunciationDetailFor(HttpExchange exchange, Admin admin, String semanticId,
                                                   String locale) throws IOException {
        PronunciationEntry entry = admin.pronunciations()
                .find(semanticId, Locale.forLanguageTag(locale)).orElse(null);
        if (entry == null || !entry.semanticId().equals(semanticId) || !canViewPronunciationEntry(admin, entry)
                || !matchesScopeFilter(admin.content(), entry.semanticId(), optionalQueryScope(exchange))) {
            WebAuthHelper.sendError(exchange, 404, "Not Found");
            return;
        }
        WebAuthHelper.sendJson(exchange, 200, GSON.toJson(
                pronunciationJson(admin, entry, canSeePronunciationProvenance(admin, entry))));
    }

    private static void sendPronunciationHistory(HttpExchange exchange, Admin admin, HttpExchange raw)
            throws IOException {
        sendPronunciationHistoryFor(exchange, admin, requiredQuery(raw, "semanticId"),
                requiredQuery(raw, "locale"));
    }

    private static void sendPronunciationHistoryFor(HttpExchange exchange, Admin admin, String semanticId,
                                                    String locale) throws IOException {
        PronunciationEntry entry = admin.pronunciations()
                .find(semanticId, Locale.forLanguageTag(locale)).orElse(null);
        if (entry == null || !entry.semanticId().equals(semanticId)) {
            WebAuthHelper.sendError(exchange, 404, "Not Found");
            return;
        }
        StoredScope stored = storedScope(admin.content(), entry.semanticId());
        if (!canReadHistory(admin, stored, SpeechPermission.PRONUNCIATION_REVIEW)
                || !matchesScopeFilter(admin.content(), entry.semanticId(), optionalQueryScope(exchange))) {
            WebAuthHelper.sendError(exchange, 404, "Not Found");
            return;
        }
        String localeTag = Locale.forLanguageTag(locale).toLanguageTag();
        List<SpeechAuditEvent> events = admin.auditEvents().stream()
                .filter(event -> event.action().startsWith("pronunciation.") && event.targetId().equals(entry.semanticId()))
                .filter(event -> admin.operator() || event.scope().equals(new SpeechAuthorizationScope(stored.scope.orElseThrow())))
                .filter(event -> event.details().getOrDefault("locale", localeTag).equals(localeTag))
                .toList();
        sendHistory(exchange, events);
    }

    private static void sendPronunciationPath(HttpExchange exchange, Admin admin, String path) throws IOException {
        String rest = path.substring((ROOT + "/pronunciations/").length());
        boolean history = rest.endsWith("/history");
        if (history) rest = rest.substring(0, rest.length() - "/history".length());
        int slash = rest.lastIndexOf('/');
        if (slash <= 0 || slash == rest.length() - 1) throw new SpeechResourceNotFoundException();
        String semanticId = rest.substring(0, slash);
        String locale = rest.substring(slash + 1);
        if (history) sendPronunciationHistoryFor(exchange, admin, semanticId, locale);
        else sendPronunciationDetailFor(exchange, admin, semanticId, locale);
    }

    private static void sendUnifiedHistory(HttpExchange exchange, Admin admin, HttpExchange raw)
            throws IOException {
        String keyId = queryParameter(raw, "keyId");
        if (keyId != null) {
            sendCatalogHistory(exchange, admin, validatePersistenceId(keyId));
            return;
        }
        sendPronunciationHistory(exchange, admin, raw);
    }

    private static void sendProviders(HttpExchange exchange, Admin admin) throws IOException {
        Optional<SpeechScope> scopeFilter = optionalQueryScope(exchange);
        Set<String> providerIds = new LinkedHashSet<>();
        for (SpeechCatalogEntry entry : admin.catalog().entries()) {
            if (!canViewCatalogEntry(admin, entry)) continue;
            if (!matchesScopeFilter(admin.content(), entry.key().semanticId(), scopeFilter)) continue;
            for (String key : List.of("provider", "providerId")) {
                String value = entry.metadata().get(key);
                if (value != null && !value.isBlank()) providerIds.add(value.strip());
            }
        }
        JsonArray providers = new JsonArray();
        providerIds.stream().sorted().forEach(id -> {
            JsonObject provider = new JsonObject();
            provider.addProperty("id", id);
            provider.add("capabilities", new JsonArray());
            providers.add(provider);
        });
        JsonObject response = new JsonObject();
        response.add("providers", providers);
        WebAuthHelper.sendJson(exchange, 200, GSON.toJson(response));
    }

    private static void sendHistory(HttpExchange exchange, List<SpeechAuditEvent> events) throws IOException {
        JsonObject response = new JsonObject();
        JsonArray array = new JsonArray();
        for (SpeechAuditEvent event : events) {
            JsonObject json = new JsonObject();
            json.addProperty("occurredAt", event.occurredAt().toString());
            json.addProperty("actorType", event.actor().type().name());
            json.addProperty("actorProvider", event.actor().provider());
            json.addProperty("scope", scopeLabel(event.scope()));
            json.addProperty("action", event.action());
            json.addProperty("targetId", event.targetId());
            json.add("details", GSON.toJsonTree(event.details()));
            array.add(json);
        }
        response.add("events", array);
        WebAuthHelper.sendJson(exchange, 200, GSON.toJson(response));
    }

    private static String scopeLabel(AuthorizationScope scope) {
        if (scope instanceof SpeechAuthorizationScope speech) {
            return speech.scope().kind() == SpeechScope.Kind.PUBLIC
                    ? "public" : "org." + speech.scope().organizationId().orElseThrow().value();
        }
        if (scope instanceof GlobalAuthorizationScope) return "global";
        return "other";
    }

    private void registerCatalog(HttpExchange exchange, Admin initial, JsonObject body) throws IOException {
        rejectUntrustedBody(body);
        if (body.has("reviewProvenance")) {
            throw new IllegalArgumentException("registration cannot supply review provenance");
        }
        SpeechResourceAuthorization.requireScoped(requiredString(body, "semanticId"));
        SpeechCatalogEntry entry = catalogEntryFromBody(body, initial.now());
        Admin admission = admit(initial);
        if (SpeechAuthorizationServiceRegistry.capabilities().failed()) {
            throw new SecurityException("AUTHORIZATION_PROVIDER_FAILED: authorization provider is unavailable");
        }
        if (SpeechAuthorizationServiceRegistry.detailedAuthorization() && !admission.operator()) {
            throw new SecurityException("CATALOG_REGISTER_OP_ONLY");
        }
        SpeechCatalogEntry observed = admission.catalog().findByPersistenceId(entry.persistenceId()).orElse(null);
        SpeechCatalog.register(entry, admission.actor(), guard(admission), suppliedScope(body),
                optionalLong(body, "expectedRevision"), true, Optional.ofNullable(observed),
                optionalReason(body));
        Admin response = admit(admission);
        sendCatalog(exchange, response, null);
    }

    private SpeechCatalogEntry catalogEntryFromBody(JsonObject body, Instant now) {
        String semanticId = requiredString(body, "semanticId");
        Locale locale = Locale.forLanguageTag(requiredString(body, "locale"));
        SpeechAssetKey key = new SpeechAssetKey(new VoiceProfileId(requiredString(body, "voiceProfile")),
                locale, semanticId, requiredInt(body, "pronunciationRevision"),
                requiredInt(body, "synthesisProfileRevision"));
        String contentHash = requiredString(body, "contentHash");
        String absAudioAssetId = optionalString(body, "absAudioAssetId");
        if (absAudioAssetId.isBlank()) absAudioAssetId = "abs-speech:sha256:" + contentHash;
        Optional<ManualProductionStatus> manual = body.has("manualProductionStatus")
                ? Optional.of(ManualProductionStatus.valueOf(requiredString(body, "manualProductionStatus")))
                : Optional.empty();
        Instant createdAt = body.has("createdAt")
                ? Instant.parse(requiredString(body, "createdAt")) : now;
        Map<String, String> metadata = new LinkedHashMap<>();
        if (body.has("metadata")) {
            if (!body.get("metadata").isJsonObject()) throw new IllegalArgumentException("metadata must be an object");
            for (Map.Entry<String, JsonElement> item : body.getAsJsonObject("metadata").entrySet()) {
                if (!item.getValue().isJsonPrimitive() || !item.getValue().getAsJsonPrimitive().isString()) {
                    throw new IllegalArgumentException("metadata values must be strings");
                }
                metadata.put(item.getKey(), item.getValue().getAsString());
            }
        }
        return new SpeechCatalogEntry(key, absAudioAssetId, contentHash,
                SpeechGranularity.valueOf(requiredString(body, "granularity")),
                body.has("status") ? SpeechAssetStatus.valueOf(requiredString(body, "status"))
                        : SpeechAssetStatus.AVAILABLE,
                SpeechAssetOrigin.valueOf(requiredString(body, "origin")), manual, createdAt, metadata);
    }

    private void reviewCatalog(HttpExchange exchange, Admin initial, String keyId, JsonObject body,
                               boolean actionPath) throws IOException {
        rejectUntrustedBody(body);
        SpeechAuthorizationServiceRegistry.requireFeature("review");
        if (body.has("legacyRecovery") && Boolean.TRUE.equals(body.get("legacyRecovery").getAsBoolean())) {
            recoverLegacyCatalog(exchange, initial, keyId, body);
            return;
        }
        Admin admission = admit(initial);
        SpeechCatalogEntry observed = admission.catalog().findByPersistenceId(keyId).orElse(null);
        if (observed == null) throw new SpeechResourceNotFoundException();
        if (!canViewCatalogEntry(admission, observed)) {
            StoredScope stored = storedScope(admission.content(), observed.key().semanticId());
            if (stored.legacy || !stored.known()
                    || !admission.permitted(stored.scope.get(), SpeechPermission.CATALOG_REVIEW)) {
                throw new SpeechResourceNotFoundException();
            }
        }
        SpeechAssetStatus status = parseCatalogDecision(body, actionPath);
        if (!admission.operator() && body.has("expectedRevision")) {
            throw new IllegalArgumentException("Catalog review requires a candidate generation");
        }
        SpeechCatalog.review(keyId, optionalString(body, "expectedGeneration"), status,
                admission.actor(), guard(admission), suppliedScope(body),
                optionalLong(body, "expectedRevision"), true, Optional.of(observed), optionalReason(body));
        Admin response = admit(admission);
        sendCatalog(exchange, response, null);
    }

    private void recoverLegacyCatalog(HttpExchange exchange, Admin initial, String keyId, JsonObject body)
            throws IOException {
        rejectUntrustedBody(body);
        Admin admission = admit(initial);
        if (!admission.operator()) throw new SecurityException("OPERATOR_REQUIRED");
        SpeechCatalogEntry observed = admission.catalog().findByPersistenceId(keyId).orElse(null);
        if (observed == null) throw new SpeechResourceNotFoundException();
        SpeechAssetStatus status = SpeechAssetStatus.valueOf(requiredString(body, "status"));
        SpeechCatalog.recoverLegacyStatus(keyId, status, admission.actor(), guard(admission),
                optionalLong(body, "expectedRevision"), true, Optional.of(observed), optionalReason(body));
        Admin response = admit(admission);
        sendCatalog(exchange, response, null);
    }

    private static SpeechAssetStatus parseCatalogDecision(JsonObject body, boolean actionPath) {
        if (actionPath && body.has("action")) {
            String action = requiredString(body, "action").toUpperCase(Locale.ROOT);
            return switch (action) {
                case "APPROVE", "APPROVED" -> SpeechAssetStatus.APPROVED;
                case "REJECT", "REJECTED" -> SpeechAssetStatus.REJECTED;
                default -> throw new IllegalArgumentException("review action must be APPROVE or REJECT");
            };
        }
        if (body.has("status")) return SpeechAssetStatus.valueOf(requiredString(body, "status"));
        if (body.has("action")) {
            String action = requiredString(body, "action").toUpperCase(Locale.ROOT);
            return switch (action) {
                case "APPROVE", "APPROVED" -> SpeechAssetStatus.APPROVED;
                case "REJECT", "REJECTED" -> SpeechAssetStatus.REJECTED;
                default -> throw new IllegalArgumentException("review action must be APPROVE or REJECT");
            };
        }
        throw new IllegalArgumentException("review decision is required");
    }

    private void editPronunciation(HttpExchange exchange, Admin initial, JsonObject body, boolean partial)
            throws IOException {
        SpeechResourceAuthorization.requireScoped(requiredString(body, "semanticId"));
        rejectUntrustedBody(body);
        if (partial) {
            String semanticId = requiredString(body, "semanticId");
            Locale locale = Locale.forLanguageTag(requiredString(body, "locale"));
            Optional<String> displayText = body.has("displayText")
                    ? Optional.of(requiredString(body, "displayText")) : Optional.empty();
            Optional<String> reading = body.has("reading")
                    ? Optional.of(optionalString(body, "reading")) : Optional.empty();
            Optional<PronunciationStrategy> strategy = body.has("strategy")
                    ? Optional.of(PronunciationStrategy.valueOf(requiredString(body, "strategy"))) : Optional.empty();
            Optional<String> providerNotation = body.has("providerNotation")
                    ? Optional.of(optionalString(body, "providerNotation")) : Optional.empty();
            Optional<Map<String, Object>> providerOverrides = body.has("providerOverrides")
                    ? Optional.of(overridesMap(body)) : Optional.empty();
            Optional<Integer> requestedRevision = optionalLong(body, "revision").map(value -> {
                if (value > Integer.MAX_VALUE) throw new IllegalArgumentException("revision is too large");
                return value.intValue();
            });
            Optional<ReviewStatus> requestedStatus = body.has("reviewStatus")
                    ? Optional.of(ReviewStatus.valueOf(requiredString(body, "reviewStatus"))) : Optional.empty();
            Admin admission = admit(initial);
            PronunciationEntry observed = admission.pronunciations()
                    .find(semanticId, locale).orElse(null);
            PronunciationDictionary.patch(semanticId, locale, displayText, reading, strategy,
                    providerNotation, providerOverrides, requestedRevision, requestedStatus,
                    admission.actor(), guard(admission), suppliedScope(body),
                    optionalLong(body, "expectedRevision"), true, Optional.ofNullable(observed),
                    optionalReason(body));
        } else {
            PronunciationEntry entry = pronunciationFromBody(body);
            Admin admission = admit(initial);
            PronunciationEntry observed = admission.pronunciations()
                    .find(entry.semanticId(), entry.locale()).orElse(null);
            PronunciationDictionary.edit(entry, admission.actor(), guard(admission),
                    suppliedScope(body), optionalLong(body, "expectedRevision"), true,
                    Optional.ofNullable(observed), optionalReason(body));
        }
        Admin response = admit(initial);
        sendPronunciations(exchange, response, null);
    }

    private void submitPronunciation(HttpExchange exchange, Admin initial, JsonObject body) throws IOException {
        rejectUntrustedBody(body);
        SpeechAuthorizationServiceRegistry.requireFeature("review");
        String semanticId = requiredString(body, "semanticId");
        Locale locale = Locale.forLanguageTag(requiredString(body, "locale"));
        Admin admission = admit(initial);
        PronunciationEntry observed = admission.pronunciations().find(semanticId, locale).orElse(null);
        PronunciationDictionary.submit(semanticId, locale, admission.actor(), guard(admission),
                suppliedScope(body), optionalLong(body, "expectedRevision"), true,
                Optional.ofNullable(observed), optionalReason(body));
        Admin response = admit(initial);
        sendPronunciations(exchange, response, null);
    }

    private void reviewPronunciation(HttpExchange exchange, Admin initial, JsonObject body) throws IOException {
        rejectUntrustedBody(body);
        SpeechAuthorizationServiceRegistry.requireFeature("review");
        String semanticId = requiredString(body, "semanticId");
        Locale locale = Locale.forLanguageTag(requiredString(body, "locale"));
        String action = body.has("action") ? requiredString(body, "action") : requiredString(body, "status");
        ReviewStatus decision = switch (action.toUpperCase(Locale.ROOT)) {
            case "APPROVE", "APPROVED" -> ReviewStatus.APPROVED;
            case "REJECT", "REJECTED" -> ReviewStatus.REJECTED;
            default -> throw new IllegalArgumentException("review action must be APPROVE or REJECT");
        };
        Admin admission = admit(initial);
        PronunciationEntry observed = admission.pronunciations().find(semanticId, locale).orElse(null);
        if (observed == null || !canViewPronunciationEntry(admission, observed)) {
            throw new SpeechResourceNotFoundException();
        }
        PronunciationDictionary.review(semanticId, locale, decision, admission.actor(), guard(admission),
                suppliedScope(body), optionalLong(body, "expectedRevision"), true, Optional.of(observed),
                optionalReason(body));
        Admin response = admit(initial);
        sendPronunciations(exchange, response, null);
    }

    private void recoverLegacyPronunciation(HttpExchange exchange, Admin initial, JsonObject body)
            throws IOException {
        rejectUntrustedBody(body);
        SpeechAuthorizationServiceRegistry.requireFeature("review");
        PronunciationEntry entry = pronunciationFromBody(body);
        if (!SpeechResourceAuthorization.isLegacyUnscoped(entry.semanticId())) {
            throw new IllegalArgumentException("entry is not unscoped legacy data");
        }
        Admin admission = admit(initial);
        if (!admission.operator()) throw new SecurityException("OPERATOR_REQUIRED");
        PronunciationEntry observed = admission.pronunciations()
                .find(entry.semanticId(), entry.locale()).orElse(null);
        if (observed == null) throw new SpeechResourceNotFoundException();
        PronunciationDictionary.recoverLegacy(entry, admission.actor(), guard(admission),
                optionalLong(body, "expectedRevision"), true, Optional.of(observed), optionalReason(body));
        Admin response = admit(initial);
        sendPronunciations(exchange, response, null);
    }

    private static PronunciationEntry pronunciationFromBody(JsonObject body) {
        Map<String, Object> overrides = overridesMap(body);
        ReviewStatus reviewStatus = body.has("reviewStatus")
                ? ReviewStatus.valueOf(requiredString(body, "reviewStatus")) : ReviewStatus.UNREVIEWED;
        return new PronunciationEntry(
                requiredString(body, "semanticId"),
                Locale.forLanguageTag(requiredString(body, "locale")),
                requiredString(body, "displayText"),
                optionalString(body, "reading"),
                PronunciationStrategy.valueOf(requiredString(body, "strategy")),
                optionalString(body, "providerNotation"),
                overrides,
                requiredInt(body, "revision"), reviewStatus);
    }

    private static Map<String, Object> overridesMap(JsonObject body) {
        if (body.has("providerOverrides") && !body.get("providerOverrides").isJsonObject()) {
            throw new IllegalArgumentException("providerOverrides must be a JSON object");
        }
        JsonObject overridesJson = body.has("providerOverrides")
                ? body.getAsJsonObject("providerOverrides") : new JsonObject();
        Map<String, Object> overrides = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> item : overridesJson.entrySet()) {
            overrides.put(item.getKey(), GSON.fromJson(item.getValue(), Object.class));
        }
        return overrides;
    }

    private static JsonObject catalogEntryJson(Admin admin, SpeechCatalogEntry entry, boolean includeProvenance) {
        JsonObject json = new JsonObject();
        boolean canReview = canReviewCatalogEntry(admin, entry);
        if (canReview) {
            json.addProperty("generation", admin.generation(entry));
        }
        json.addProperty("canPreview", canPreviewCatalogEntry(admin, entry));
        json.addProperty("canReview", canReview);
        json.addProperty("canViewHistory", canReadHistory(admin,
                storedScope(admin.content(), entry.key().semanticId()), SpeechPermission.CATALOG_REVIEW));
        json.addProperty("keyId", entry.persistenceId());
        json.addProperty("voiceProfile", entry.key().voiceProfile().value());
        json.addProperty("locale", entry.key().locale().toLanguageTag());
        json.addProperty("semanticId", entry.key().semanticId());
        json.addProperty("pronunciationRevision", entry.key().pronunciationRevision());
        json.addProperty("synthesisProfileRevision", entry.key().synthesisProfileRevision());
        json.addProperty("absAudioAssetId", entry.absAudioAssetId());
        json.addProperty("contentHash", entry.contentHash());
        json.addProperty("granularity", entry.granularity().name());
        json.addProperty("status", entry.status().name());
        json.addProperty("origin", entry.origin().name());
        entry.manualProductionStatus().ifPresent(value -> json.addProperty("manualProductionStatus", value.name()));
        json.addProperty("createdAt", entry.createdAt().toString());
        if (includeProvenance) {
            entry.reviewProvenance().ifPresent(value -> json.add("reviewProvenance", reviewProvenanceJson(value)));
        }
        json.add("metadata", GSON.toJsonTree(entry.metadata()));
        return json;
    }

    private static JsonObject pronunciationJson(Admin admin, PronunciationEntry entry, boolean includeProvenance) {
        JsonObject json = new JsonObject();
        boolean canEdit = canEditPronunciationEntry(admin, entry);
        json.addProperty("canEdit", canEdit);
        json.addProperty("canSubmit", canEdit && entry.reviewStatus() == ReviewStatus.UNREVIEWED
                && SpeechAuthorizationServiceRegistry.capabilities().reviewWorkflow());
        json.addProperty("canReview", canReviewPronunciationEntry(admin, entry));
        json.addProperty("canViewHistory", canReadHistory(admin,
                storedScope(admin.content(), entry.semanticId()), SpeechPermission.PRONUNCIATION_REVIEW));
        json.addProperty("semanticId", entry.semanticId());
        json.addProperty("locale", entry.locale().toLanguageTag());
        json.addProperty("displayText", entry.displayText());
        json.addProperty("reading", entry.reading());
        json.addProperty("strategy", entry.strategy().name());
        json.addProperty("providerNotation", entry.providerNotation());
        json.add("providerOverrides", GSON.toJsonTree(entry.providerOverrides()));
        json.addProperty("revision", entry.revision());
        json.addProperty("reviewStatus", entry.reviewStatus().name());
        if (includeProvenance) {
            entry.reviewProvenance().ifPresent(value -> json.add("reviewProvenance", reviewProvenanceJson(value)));
        }
        return json;
    }

    private static JsonObject reviewProvenanceJson(
            io.github.liquidcatmofu.abs.speech.SpeechReviewProvenance value) {
        JsonObject json = new JsonObject();
        json.addProperty("reviewerType", value.reviewer().type().name());
        json.addProperty("scope", scopeLabel(value.scope()));
        json.addProperty("reviewedAt", value.reviewedAt().toString());
        value.reason().ifPresent(reason -> json.addProperty("reason", reason));
        return json;
    }

    private static boolean matchesCatalog(SpeechCatalogEntry entry, String query) {
        if (query == null || query.isBlank()) return true;
        String needle = Normalizer.normalize(query.strip(), Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
        List<String> values = new ArrayList<>();
        values.add(entry.persistenceId());
        values.add(entry.key().semanticId());
        values.add(entry.key().locale().toLanguageTag());
        values.add(entry.key().voiceProfile().value());
        values.add(entry.status().name());
        values.add(entry.origin().name());
        values.add(entry.absAudioAssetId());
        values.addAll(entry.metadata().keySet());
        values.addAll(entry.metadata().values());
        return values.stream().anyMatch(value -> value != null
                && Normalizer.normalize(value, Normalizer.Form.NFC).toLowerCase(Locale.ROOT).contains(needle));
    }

    private static boolean matchesPronunciation(PronunciationEntry entry, String query) {
        if (query == null || query.isBlank()) return true;
        String needle = Normalizer.normalize(query.strip(), Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
        List<String> values = List.of(entry.semanticId(), entry.locale().toLanguageTag(),
                entry.displayText(), entry.reading(), entry.providerNotation(),
                entry.reviewStatus().name(), entry.strategy().name());
        return values.stream().anyMatch(value -> value != null
                && Normalizer.normalize(value, Normalizer.Form.NFC).toLowerCase(Locale.ROOT).contains(needle));
    }

    private static String catalogKey(String path, String suffix) {
        String middle = path.substring((ROOT + "/catalog/").length(), path.length() - suffix.length());
        if (middle.contains("/")) throw new SpeechResourceNotFoundException();
        return validatePersistenceId(middle);
    }

    private static String validatePersistenceId(String value) {
        if (value == null || !value.matches("[0-9a-f]{64}")) {
            throw new SpeechResourceNotFoundException();
        }
        return value;
    }

    private static String queryParameter(HttpExchange exchange, String key) {
        String query = exchange.getRequestURI().getRawQuery();
        if (query == null || query.isBlank()) return null;
        for (String pair : query.split("&")) {
            String[] kv = pair.split("=", 2);
            String name = URLDecoder.decode(kv[0], StandardCharsets.UTF_8);
            if (!name.equals(key)) continue;
            return kv.length == 2 ? URLDecoder.decode(kv[1], StandardCharsets.UTF_8) : "";
        }
        return null;
    }

    private static String requiredQuery(HttpExchange exchange, String key) {
        String value = queryParameter(exchange, key);
        if (value == null || value.isBlank()) throw new IllegalArgumentException(key + " is required");
        return value;
    }

    private static Optional<SpeechScope> optionalQueryScope(HttpExchange exchange) {
        String raw = queryParameter(exchange, "scope");
        if (raw == null || raw.isBlank()) return Optional.empty();
        return Optional.of(parseScopeString(raw));
    }

    private static Optional<SpeechScope> suppliedScope(JsonObject body) {
        if (!body.has("scope") || body.get("scope").isJsonNull()) return Optional.empty();
        JsonElement value = body.get("scope");
        if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) {
            return Optional.of(parseScopeString(value.getAsString()));
        }
        if (!value.isJsonObject()) throw new IllegalArgumentException("scope must be a string or object");
        JsonObject object = value.getAsJsonObject();
        String kind = requiredString(object, "kind");
        if (kind.equalsIgnoreCase("PUBLIC")) return Optional.of(SpeechScope.publicScope());
        if (kind.equalsIgnoreCase("ORGANIZATION")) {
            String org = requiredString(object, "organizationId");
            return Optional.of(SpeechScope.organization(new OrganizationId(org)));
        }
        throw new IllegalArgumentException("invalid scope kind");
    }

    private static SpeechScope parseScopeString(String raw) {
        String text = Normalizer.normalize(raw.strip(), Normalizer.Form.NFC);
        if (text.equalsIgnoreCase("public")) return SpeechScope.publicScope();
        if (text.startsWith("org.")) {
            String rest = text.substring(4);
            int colon = rest.indexOf(':');
            String org = colon < 0 ? rest : rest.substring(0, colon);
            return SpeechScope.organization(new OrganizationId(org));
        }
        if (text.regionMatches(true, 0, "ORGANIZATION:", 0, "ORGANIZATION:".length())) {
            return SpeechScope.organization(new OrganizationId(
                    text.substring("ORGANIZATION:".length())));
        }
        int colon = text.indexOf(':');
        if (colon > 0 && text.substring(0, colon).equalsIgnoreCase("organization")) {
            return SpeechScope.organization(new OrganizationId(text.substring(colon + 1)));
        }
        throw new IllegalArgumentException("invalid scope");
    }

    private static boolean matchesScopeFilter(ManagementStateContent content, String semanticId,
                                              Optional<SpeechScope> filter) {
        if (filter == null || filter.isEmpty()) return true;
        StoredScope stored = storedScope(content, semanticId);
        return stored.known() && stored.scope.get().equals(filter.get());
    }

    private static Optional<Long> optionalLong(JsonObject body, String field) {
        if (!body.has(field) || body.get(field).isJsonNull()) return Optional.empty();
        JsonElement value = body.get(field);
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
            throw new IllegalArgumentException(field + " must be a non-negative integer");
        }
        String text = value.getAsString();
        if (!text.matches("0|[1-9][0-9]*")) throw new IllegalArgumentException(field + " must be a non-negative integer");
        try {
            return Optional.of(Long.parseLong(text));
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(field + " is too large", e);
        }
    }

    private static Optional<String> optionalReason(JsonObject body) {
        String reason = optionalString(body, "reason");
        return reason.isBlank() ? Optional.empty() : Optional.of(reason);
    }

    private static String requiredString(JsonObject body, String field) {
        if (!body.has(field) || !body.get(field).isJsonPrimitive()
                || !body.getAsJsonPrimitive(field).isString()) {
            throw new IllegalArgumentException(field + " is required");
        }
        return body.get(field).getAsString();
    }

    private static String optionalString(JsonObject body, String field) {
        if (!body.has(field)) return "";
        if (!body.get(field).isJsonPrimitive() || !body.getAsJsonPrimitive(field).isString()) {
            throw new IllegalArgumentException(field + " must be a string");
        }
        return body.get(field).getAsString();
    }

    private static int requiredInt(JsonObject body, String field) {
        if (!body.has(field) || !body.get(field).isJsonPrimitive()
                || !body.getAsJsonPrimitive(field).isNumber()) {
            throw new IllegalArgumentException(field + " must be a non-negative integer");
        }
        String value = body.get(field).getAsString();
        if (!value.matches("0|[1-9][0-9]*")) throw new IllegalArgumentException(field + " must be a non-negative integer");
        try {
            return Integer.parseInt(value);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException(field + " must be an integer", e);
        }
    }

    private static JsonObject readRequestJson(HttpExchange exchange) throws IOException {
        try {
            return RequestBodyReader.readJson(exchange);
        } catch (RequestBodyReader.PayloadTooLargeException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("invalid JSON body", e);
        }
    }

    private static JsonObject withDefaultStatus(JsonObject body, SpeechAssetStatus status) {
        if (!body.has("status") && !body.has("action")) body.addProperty("status", status.name());
        return body;
    }

    private static void rejectUntrustedBody(JsonObject body) {
        for (String key : body.keySet()) {
            if (UNTRUSTED_KEYS.contains(key.toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException("untrusted input field: " + key);
            }
        }
    }

    private static void rejectUntrustedQuery(HttpExchange exchange) {
        String query = exchange.getRequestURI().getRawQuery();
        if (query == null || query.isBlank()) return;
        for (String pair : query.split("&")) {
            String name = URLDecoder.decode(pair.split("=", 2)[0], StandardCharsets.UTF_8);
            if (UNTRUSTED_KEYS.contains(name.toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException("untrusted input parameter: " + name);
            }
        }
    }

    private static String safeMessage(IllegalArgumentException failure) {
        String message = failure.getMessage();
        if (message == null || message.isBlank()) return "Invalid request";
        return message.length() > 200 ? "Invalid request" : message;
    }
}
