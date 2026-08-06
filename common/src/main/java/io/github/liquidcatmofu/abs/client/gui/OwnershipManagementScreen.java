package io.github.liquidcatmofu.abs.client.gui;

import dev.architectury.networking.NetworkManager;
import io.github.liquidcatmofu.abs.client.PlacementManagementOption;
import io.github.liquidcatmofu.abs.client.PlacementManagementState;
import io.github.liquidcatmofu.abs.network.ABSNetwork;
import io.netty.buffer.Unpooled;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;

import java.util.List;

@Environment(EnvType.CLIENT)
public final class OwnershipManagementScreen extends Screen {
    private static final int PANEL_WIDTH = 340;
    private static final int PAGE_SIZE = 6;

    private PlacementManagementState state;
    private PlacementManagementOption selected;
    private Button applyButton;
    private int page;

    public OwnershipManagementScreen(PlacementManagementState state) {
        super(Component.literal("ABS 管理端末"));
        this.state = state;
        this.selected = initialSelection(state.options());
        this.page = selectedPage(state.options());
    }

    @Override
    protected void init() {
        int left = (width - PANEL_WIDTH) / 2;
        int top = Math.max(10, (height - 236) / 2);
        List<PlacementManagementOption> selectable = state.options().stream()
                .filter(PlacementManagementOption::selectable).toList();
        if (!selectable.isEmpty()) {
            if (selected == null || !selectable.contains(selected)) selected = selectable.get(0);
            addRenderableWidget(CycleButton.<PlacementManagementOption>builder(
                            value -> Component.literal(value.displayName()))
                    .withValues(selectable).withInitialValue(selected)
                    .create(left, top + 46, PANEL_WIDTH, 20,
                            Component.literal("設置帰属"),
                            (button, value) -> {
                                selected = value;
                                refreshApplyButton();
                            }));
        }
        applyButton = Button.builder(Component.literal("この帰属を使用"), button -> applySelection())
                .bounds(left, top + 72, 150, 20).build();
        addRenderableWidget(applyButton);
        addRenderableWidget(Button.builder(Component.literal("閉じる"), button -> onClose())
                .bounds(left + 240, top + 72, 100, 20).build());

        int pageCount = pageCount();
        if (page >= pageCount) page = Math.max(0, pageCount - 1);
        Button previous = Button.builder(Component.literal("<"), button -> {
                    page = Math.max(0, page - 1);
                    rebuildWidgets();
                }).bounds(left, top + 199, 32, 20).build();
        previous.active = page > 0;
        addRenderableWidget(previous);
        Button next = Button.builder(Component.literal(">"), button -> {
                    page = Math.min(pageCount() - 1, page + 1);
                    rebuildWidgets();
                }).bounds(left + 38, top + 199, 32, 20).build();
        next.active = page + 1 < pageCount;
        addRenderableWidget(next);
        refreshApplyButton();
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        int left = (width - PANEL_WIDTH) / 2;
        int top = Math.max(10, (height - 236) / 2);
        graphics.drawCenteredString(font, title, width / 2, top, 0xFFFFFF);
        graphics.drawString(font, Component.literal("現在: " + state.currentDisplay()),
                left, top + 17, 0xFFFFFF);
        graphics.drawString(font, Component.literal("有効期間: " + state.lifetimeDisplay()),
                left, top + 29, 0xA0A0A0);
        graphics.drawString(font, Component.literal("組織情報と利用可能な設置帰属"),
                left, top + 103, 0xFFFFFF);
        graphics.fill(left, top + 115, left + PANEL_WIDTH, top + 116, 0xFF606060);

        int start = page * PAGE_SIZE;
        int end = Math.min(state.options().size(), start + PAGE_SIZE);
        for (int i = start; i < end; i++) {
            PlacementManagementOption option = state.options().get(i);
            int y = top + 122 + (i - start) * 12;
            int color = option.selectable() ? 0xFFFFFF : 0x808080;
            String marker = option.selected() ? "● " : "  ";
            graphics.drawString(font, Component.literal(font.plainSubstrByWidth(
                    marker + option.displayName(), 138)), left, y, color);
            graphics.drawString(font, Component.literal(font.plainSubstrByWidth(
                    option.detail(), PANEL_WIDTH - 146)), left + 142, y, color);
        }
        graphics.drawString(font, Component.literal((page + 1) + " / " + pageCount()),
                left + 80, top + 205, 0xA0A0A0);
        if (state.operationResult() && !state.message().isBlank()) {
            graphics.drawCenteredString(font, Component.literal(state.message()),
                    width / 2, top + 219, state.success() ? 0x80FF80 : 0xFF8080);
        }
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    public void updateState(PlacementManagementState replacement) {
        state = replacement;
        selected = initialSelection(replacement.options());
        page = selectedPage(replacement.options());
        rebuildWidgets();
    }

    private void applySelection() {
        if (selected == null || !selected.selectable()) return;
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        buffer.writeUtf(selected.kind(), 16);
        buffer.writeUtf(selected.identity(), 128);
        NetworkManager.sendToServer(ABSNetwork.OWNERSHIP_MANAGEMENT_SELECT, buffer);
        if (applyButton != null) applyButton.active = false;
    }

    private void refreshApplyButton() {
        if (applyButton != null) {
            applyButton.active = selected != null && selected.selectable()
                    && (!selected.selected() || !state.sessionSelection());
        }
    }

    private int pageCount() {
        return Math.max(1, (state.options().size() + PAGE_SIZE - 1) / PAGE_SIZE);
    }

    private static PlacementManagementOption initialSelection(
            List<PlacementManagementOption> options) {
        return options.stream().filter(PlacementManagementOption::selected)
                .filter(PlacementManagementOption::selectable).findFirst()
                .orElseGet(() -> options.stream().filter(PlacementManagementOption::selectable)
                        .findFirst().orElse(null));
    }

    private static int selectedPage(List<PlacementManagementOption> options) {
        for (int i = 0; i < options.size(); i++) {
            if (options.get(i).selected()) return i / PAGE_SIZE;
        }
        return 0;
    }
}
