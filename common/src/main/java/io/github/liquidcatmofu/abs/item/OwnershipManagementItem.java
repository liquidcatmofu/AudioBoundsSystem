package io.github.liquidcatmofu.abs.item;

import io.github.liquidcatmofu.abs.network.ABSNetwork;
import io.github.liquidcatmofu.abs.server.WorldObjectPlacementSelections;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

import java.time.Instant;
import java.util.List;

public final class OwnershipManagementItem extends Item {
    public OwnershipManagementItem(Properties properties) {
        super(properties.stacksTo(1));
    }

    @Override
    public InteractionResultHolder<ItemStack> use(
            Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (player instanceof ServerPlayer serverPlayer) {
            boolean operator = serverPlayer.getServer().getPlayerList()
                    .isOp(serverPlayer.getGameProfile());
            if (player.isShiftKeyDown()) {
                try {
                    var choice = WorldObjectPlacementSelections.cycleSessionSelection(
                            serverPlayer, operator, Instant.now());
                    player.displayClientMessage(Component.literal(
                            "[ABS] 設置帰属: " + choice.displayName()
                                    + "（変更またはログアウトまで）"), true);
                } catch (RuntimeException exception) {
                    String detail = exception.getMessage() == null
                            ? exception.getClass().getSimpleName() : exception.getMessage();
                    player.displayClientMessage(Component.literal(
                            "[ABS] 設置帰属を変更できません: " + detail), true);
                }
            } else {
                ABSNetwork.openOwnershipManagement(serverPlayer, false, true, "");
            }
        }
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide());
    }

    @Override
    public void appendHoverText(
            ItemStack stack, @Nullable Level level, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("tooltip.abs.ownership_management.use"));
        tooltip.add(Component.translatable("tooltip.abs.ownership_management.shortcut"));
    }
}
