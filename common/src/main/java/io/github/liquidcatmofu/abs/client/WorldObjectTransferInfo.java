package io.github.liquidcatmofu.abs.client;

import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;

@Environment(EnvType.CLIENT)
public record WorldObjectTransferInfo(
        String requestId,
        String sourceDisplay,
        String targetDisplay,
        String expiresAtDisplay,
        boolean canAccept,
        boolean canReject,
        boolean canCancel
) {}
