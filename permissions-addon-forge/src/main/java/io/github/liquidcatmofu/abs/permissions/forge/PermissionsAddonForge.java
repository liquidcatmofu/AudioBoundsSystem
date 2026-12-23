package io.github.liquidcatmofu.abs.permissions.forge;

import dev.architectury.platform.forge.EventBuses;
import io.github.liquidcatmofu.abs.permissions.PermissionsAddon;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;

@Mod(PermissionsAddon.MOD_ID)
public final class PermissionsAddonForge {
    public PermissionsAddonForge() {
        EventBuses.registerModEventBus(PermissionsAddon.MOD_ID, FMLJavaModLoadingContext.get().getModEventBus());
        PermissionsAddon.init();
    }
}
