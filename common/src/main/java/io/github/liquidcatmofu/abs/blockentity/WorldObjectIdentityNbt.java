package io.github.liquidcatmofu.abs.blockentity;

import io.github.liquidcatmofu.abs.authorization.OrganizationId;
import io.github.liquidcatmofu.abs.authorization.WorldObjectId;
import io.github.liquidcatmofu.abs.authorization.WorldObjectIdentity;
import io.github.liquidcatmofu.abs.authorization.WorldObjectOwner;
import net.minecraft.nbt.CompoundTag;

import java.util.Optional;
import java.util.UUID;

final class WorldObjectIdentityNbt {
    private static final String KEY_OBJECT_ID = "WorldObjectId";
    private static final String KEY_OWNER = "WorldObjectOwner";
    private static final String KEY_OWNER_KIND = "Kind";
    private static final String KEY_PLAYER_ID = "PlayerId";
    private static final String KEY_ORGANIZATION_ID = "OrganizationId";
    private static final String KEY_OWNERSHIP_REVISION = "OwnershipRevision";

    private WorldObjectIdentityNbt() {}

    static void save(CompoundTag tag, WorldObjectIdentity identity) {
        if (identity == null) return;
        tag.putUUID(KEY_OBJECT_ID, identity.objectId().value());
        tag.putLong(KEY_OWNERSHIP_REVISION, identity.ownershipRevision());
        CompoundTag owner = new CompoundTag();
        owner.putString(KEY_OWNER_KIND, identity.owner().kind().name());
        identity.owner().playerId().ifPresent(value -> owner.putUUID(KEY_PLAYER_ID, value));
        identity.owner().organizationId().ifPresent(value ->
                owner.putString(KEY_ORGANIZATION_ID, value.value()));
        tag.put(KEY_OWNER, owner);
    }

    static Optional<WorldObjectIdentity> load(CompoundTag tag) {
        if (!tag.hasUUID(KEY_OBJECT_ID) || !tag.contains(KEY_OWNER)) return Optional.empty();
        try {
            CompoundTag ownerTag = tag.getCompound(KEY_OWNER);
            WorldObjectOwner.Kind kind = WorldObjectOwner.Kind.valueOf(
                    ownerTag.getString(KEY_OWNER_KIND));
            Optional<UUID> playerId = ownerTag.hasUUID(KEY_PLAYER_ID)
                    ? Optional.of(ownerTag.getUUID(KEY_PLAYER_ID)) : Optional.empty();
            String organizationValue = ownerTag.getString(KEY_ORGANIZATION_ID);
            Optional<OrganizationId> organizationId = organizationValue.isBlank()
                    ? Optional.empty() : Optional.of(new OrganizationId(organizationValue));
            WorldObjectOwner owner = new WorldObjectOwner(kind, playerId, organizationId);
            return Optional.of(new WorldObjectIdentity(
                    new WorldObjectId(tag.getUUID(KEY_OBJECT_ID)), owner,
                    tag.getLong(KEY_OWNERSHIP_REVISION)));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
