package io.github.liquidcatmofu.authorization.api;
import io.github.liquidcatmofu.abs.authorization.Organization;
import io.github.liquidcatmofu.abs.authorization.OrganizationId;
import java.util.List;
import java.util.Optional;
/** Organization reference information only; does not expose grants or mutation access. */
public interface OrganizationDirectory {
    Snapshot snapshot();
    default List<Organization> organizations() { return snapshot().organizations(); }
    default List<Membership> memberships() { return snapshot().memberships(); }
    default Optional<Organization> find(OrganizationId id) {
        return organizations().stream().filter(value -> value.id().equals(id)).findFirst();
    }
    record Snapshot(List<Organization> organizations, List<Membership> memberships) {
        public Snapshot { organizations = List.copyOf(organizations); memberships = List.copyOf(memberships); }
    }
}
