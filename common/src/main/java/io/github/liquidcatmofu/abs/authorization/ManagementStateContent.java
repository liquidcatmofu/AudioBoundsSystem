package io.github.liquidcatmofu.abs.authorization;

import io.github.liquidcatmofu.abs.speech.PronunciationDictionarySnapshot;
import io.github.liquidcatmofu.abs.speech.SpeechCatalogSnapshot;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public record ManagementStateContent(
        List<Organization> organizations,
        List<OrganizationMembership> memberships,
        List<AuthorizationGrant> grants,
        List<OwnershipTransferRequest> ownershipTransfers,
        SpeechCatalogSnapshot catalog,
        PronunciationDictionarySnapshot pronunciationDictionary
) {
    public ManagementStateContent {
        organizations = unique(organizations, organization -> organization.id().value(), "organization");
        memberships = unique(memberships,
                membership -> membership.organizationId().value() + ':' + membership.playerId(), "membership");
        grants = unique(grants, AuthorizationGrant::grantId, "grant");
        ownershipTransfers = unique(ownershipTransfers, OwnershipTransferRequest::requestId, "ownership transfer");
        if (catalog == null) throw new IllegalArgumentException("speech catalog is required");
        if (pronunciationDictionary == null) {
            throw new IllegalArgumentException("pronunciation dictionary is required");
        }

        Map<OrganizationId, Organization> knownOrganizations = new LinkedHashMap<>();
        organizations.forEach(organization -> knownOrganizations.put(organization.id(), organization));
        for (OrganizationMembership membership : memberships) {
            if (!knownOrganizations.containsKey(membership.organizationId())) {
                throw new IllegalArgumentException("membership references an unknown organization");
            }
        }
    }

    public ManagementStateContent withCatalog(SpeechCatalogSnapshot replacement) {
        return new ManagementStateContent(organizations, memberships, grants, ownershipTransfers,
                replacement, pronunciationDictionary);
    }

    public ManagementStateContent withPronunciationDictionary(PronunciationDictionarySnapshot replacement) {
        return new ManagementStateContent(organizations, memberships, grants, ownershipTransfers,
                catalog, replacement);
    }

    public static ManagementStateContent empty() {
        return new ManagementStateContent(List.of(), List.of(), List.of(), List.of(),
                SpeechCatalogSnapshot.empty(), PronunciationDictionarySnapshot.empty());
    }

    private static <T, K> List<T> unique(List<T> values, java.util.function.Function<T, K> key,
                                          String label) {
        if (values == null) throw new IllegalArgumentException(label + " list is required");
        Map<K, T> unique = new LinkedHashMap<>();
        for (T value : values) {
            if (value == null || unique.putIfAbsent(key.apply(value), value) != null) {
                throw new IllegalArgumentException(label + " list contains null or duplicate identity");
            }
        }
        return List.copyOf(unique.values());
    }
}
