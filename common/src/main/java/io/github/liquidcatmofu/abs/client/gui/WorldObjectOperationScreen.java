package io.github.liquidcatmofu.abs.client.gui;

import io.github.liquidcatmofu.abs.client.WorldObjectAccessInfo;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.core.BlockPos;

@Environment(EnvType.CLIENT)
public interface WorldObjectOperationScreen {
    BlockPos worldObjectPos();

    default void onWorldObjectAccess(WorldObjectAccessInfo access) {}

    default void onWorldObjectOperationResult(
            String operation, boolean success, String message, String copyValue) {}
}
