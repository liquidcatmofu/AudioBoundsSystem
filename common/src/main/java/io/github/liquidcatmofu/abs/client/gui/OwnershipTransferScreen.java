package io.github.liquidcatmofu.abs.client.gui;

import dev.architectury.networking.NetworkManager;
import io.github.liquidcatmofu.abs.network.ABSNetwork;
import io.github.liquidcatmofu.abs.client.WorldObjectAccessInfo;
import io.netty.buffer.Unpooled;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;

import java.util.List;

@Environment(EnvType.CLIENT)
public final class OwnershipTransferScreen extends Screen implements WorldObjectOperationScreen {
    private enum TargetKind { PERSONAL, ORGANIZATION, PUBLIC }

    private final BlockPos pos;
    private final Screen parent;
    private final String ownerDisplay;
    private final List<String> activeRequestIds;
    private TargetKind targetKind = TargetKind.PERSONAL;
    private EditBox target;
    private EditBox requestId;
    private EditBox reason;
    private Component status = Component.empty();
    private String copyValue = "";
    private boolean lastSuccess;

    public OwnershipTransferScreen(
            BlockPos pos, Screen parent, String ownerDisplay, List<String> activeRequestIds) {
        super(Component.literal("ABS Ownership Transfer"));
        this.pos = pos;
        this.parent = parent;
        this.ownerDisplay = ownerDisplay;
        this.activeRequestIds = List.copyOf(activeRequestIds);
    }

    @Override
    protected void init() {
        int left = (width - 320) / 2;
        int top = Math.max(18, (height - 190) / 2);
        addRenderableWidget(CycleButton.<TargetKind>builder(value -> Component.literal(value.name()))
                .withValues(TargetKind.values()).withInitialValue(targetKind)
                .create(left, top + 30, 320, 20, Component.literal("Target"),
                        (button, value) -> targetKind = value));
        target = new EditBox(font, left, top + 54, 320, 20, Component.literal("Target ID"));
        target.setMaxLength(128);
        target.setHint(Component.literal("Personal: player name/UUID, Organization: organization ID"));
        addRenderableWidget(target);
        addRenderableWidget(Button.builder(Component.literal("Request transfer"), button ->
                        send("REQUEST", targetKind.name(), target.getValue()))
                .bounds(left, top + 78, 130, 20).build());

        requestId = new EditBox(font, left, top + 106, 210, 20, Component.literal("Request ID"));
        requestId.setMaxLength(36);
        requestId.setHint(Component.literal("requestId UUID"));
        if (!activeRequestIds.isEmpty()) {
            requestId.setValue(activeRequestIds.get(0));
            status = Component.literal("この機器には未完了の移転リクエストがあります。承認・拒否・取消を選べます。");
        }
        addRenderableWidget(requestId);
        addRenderableWidget(Button.builder(Component.literal("Copy"), button -> {
                    if (!copyValue.isBlank()) Minecraft.getInstance().keyboardHandler.setClipboard(copyValue);
                }).bounds(left + 214, top + 106, 50, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Accept"), button ->
                        send("ACCEPT", requestId.getValue(), ""))
                .bounds(left, top + 130, 72, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Cancel"), button ->
                        send("CANCEL", requestId.getValue(), ""))
                .bounds(left + 76, top + 130, 72, 20).build());
        reason = new EditBox(font, left + 152, top + 130, 168, 20, Component.literal("Reject reason"));
        reason.setMaxLength(128);
        reason.setHint(Component.literal("Reject reason (Enter to reject)"));
        reason.setResponder(value -> {});
        addRenderableWidget(reason);
        addRenderableWidget(Button.builder(Component.literal("Reject"), button ->
                        send("REJECT", requestId.getValue(), reason.getValue()))
                .bounds(left + 268, top + 106, 52, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Back"), button -> onClose())
                .bounds(left + 248, top + 158, 72, 20).build());
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        int top = Math.max(18, (height - 190) / 2);
        graphics.drawCenteredString(font, title, width / 2, top, 0xFFFFFF);
        graphics.drawCenteredString(font, Component.literal("Current owner: " + ownerDisplay),
                width / 2, top + 14, 0xA0A0A0);
        super.render(graphics, mouseX, mouseY, partialTick);
        if (!status.getString().isBlank()) {
            graphics.drawCenteredString(font, status, width / 2, top + 180,
                    lastSuccess ? 0x80FF80 : 0xFF8080);
        }
    }

    private void send(String action, String value1, String value2) {
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        buffer.writeBlockPos(pos);
        buffer.writeUtf(action, 16);
        buffer.writeUtf(value1 == null ? "" : value1, 128);
        buffer.writeUtf(value2 == null ? "" : value2, 128);
        NetworkManager.sendToServer(ABSNetwork.WORLD_OBJECT_TRANSFER_OPERATION, buffer);
        status = Component.literal("Waiting for server...");
        copyValue = "";
        lastSuccess = false;
    }

    @Override
    public BlockPos worldObjectPos() {
        return pos;
    }

    @Override
    public void onWorldObjectOperationResult(
            String operation, boolean success, String message, String returnedCopyValue) {
        status = Component.literal(message);
        lastSuccess = success;
        copyValue = success && returnedCopyValue != null ? returnedCopyValue : "";
        if (!copyValue.isBlank()) requestId.setValue(copyValue);
    }

    @Override
    public void onWorldObjectAccess(WorldObjectAccessInfo access) {
        if (parent instanceof WorldObjectOperationScreen screen) {
            screen.onWorldObjectAccess(access);
        }
    }

    @Override
    public void onClose() {
        Minecraft.getInstance().setScreen(parent);
    }
}
