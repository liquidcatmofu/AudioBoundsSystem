package io.github.liquidcatmofu.abs.blockentity;

import io.github.liquidcatmofu.abs.authorization.OrganizationId;
import io.github.liquidcatmofu.abs.authorization.WorldObjectId;
import io.github.liquidcatmofu.abs.authorization.WorldObjectIdentity;
import io.github.liquidcatmofu.abs.authorization.WorldObjectOwner;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorldObjectIdentityNbtTest {
    @Test
    void roundTripsEveryOwnerKindWithoutChangingObjectIdentity() {
        List<WorldObjectOwner> owners = List.of(
                WorldObjectOwner.personal(UUID.randomUUID()),
                WorldObjectOwner.organization(new OrganizationId("metro_a")),
                WorldObjectOwner.publicOwnership());

        for (WorldObjectOwner owner : owners) {
            WorldObjectIdentity identity = new WorldObjectIdentity(
                    WorldObjectId.create(), owner, 7);
            CompoundTag tag = new CompoundTag();

            WorldObjectIdentityNbt.save(tag, identity);

            assertEquals(identity, WorldObjectIdentityNbt.load(tag).orElseThrow());
        }
    }

    @Test
    void missingOrInvalidOwnershipFailsClosed() {
        assertTrue(WorldObjectIdentityNbt.load(new CompoundTag()).isEmpty());

        CompoundTag invalid = new CompoundTag();
        invalid.putUUID("WorldObjectId", UUID.randomUUID());
        CompoundTag owner = new CompoundTag();
        owner.putString("Kind", "ORGANIZATION");
        invalid.put("WorldObjectOwner", owner);
        assertTrue(WorldObjectIdentityNbt.load(invalid).isEmpty());
    }
}
