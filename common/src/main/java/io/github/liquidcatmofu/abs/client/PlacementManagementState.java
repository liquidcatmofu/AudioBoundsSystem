package io.github.liquidcatmofu.abs.client;

import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;

import java.util.List;

@Environment(EnvType.CLIENT)
public record PlacementManagementState(
        String currentDisplay,
        String lifetimeDisplay,
        boolean sessionSelection,
        List<PlacementManagementOption> options,
        boolean operationResult,
        boolean success,
        String message
) {
    public PlacementManagementState {
        options = List.copyOf(options);
    }
}
