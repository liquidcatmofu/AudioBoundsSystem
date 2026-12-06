package io.github.liquidcatmofu.authorization.api;
import io.github.liquidcatmofu.abs.authorization.Organization;
import io.github.liquidcatmofu.abs.authorization.OrganizationId;
import java.util.List;
import java.util.Optional;
public interface OrganizationDirectory {
    List<Organization> organizations();
    List<Membership> memberships();
    default Optional<Organization> find(OrganizationId id) {
        return organizations().stream().filter(value -> value.id().equals(id)).findFirst();
    }
}
