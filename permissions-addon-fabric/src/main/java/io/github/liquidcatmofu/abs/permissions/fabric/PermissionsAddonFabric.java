package io.github.liquidcatmofu.abs.permissions.fabric;

import io.github.liquidcatmofu.abs.permissions.PermissionsAddon;
import net.fabricmc.api.ModInitializer;

public final class PermissionsAddonFabric implements ModInitializer {
    @Override
    public void onInitialize() {
        PermissionsAddon.init();
    }
}
