package io.github.liquidcatmofu.abs.client;

import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.core.BlockPos;

import java.util.List;

@Environment(EnvType.CLIENT)
public record WorldObjectAccessInfo(
        BlockPos pos,
        String ownerDisplay,
        String objectId,
        long ownershipRevision,
        boolean canConfigure,
        boolean canTrigger,
        boolean canLink,
        boolean canTransfer,
        List<WorldObjectTransferInfo> activeTransfers
) {
    public WorldObjectAccessInfo {
        activeTransfers = List.copyOf(activeTransfers);
    }
}
