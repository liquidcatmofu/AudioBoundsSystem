package io.github.liquidcatmofu.abs.client;

import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;

@Environment(EnvType.CLIENT)
public record PlacementManagementOption(
        String kind,
        String identity,
        String displayName,
        String detail,
        boolean selectable,
        boolean selected
) {}
