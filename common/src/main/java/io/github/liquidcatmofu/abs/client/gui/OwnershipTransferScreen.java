package io.github.liquidcatmofu.abs.client.gui;

import dev.architectury.networking.NetworkManager;
import io.github.liquidcatmofu.abs.network.ABSNetwork;
import io.github.liquidcatmofu.abs.client.WorldObjectAccessInfo;
import io.github.liquidcatmofu.abs.client.WorldObjectTransferInfo;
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
    private String ownerDisplay;
    private boolean canRequest;
    private List<WorldObjectTransferInfo> activeTransfers;
    private TargetKind targetKind = TargetKind.PERSONAL;
    private EditBox target;
    private EditBox requestId;
    private EditBox reason;
    private Button requestButton;
    private Component status = Component.empty();
    private Button acceptButton;
    private Button rejectButton;
    private Button cancelButton;
    private boolean lastSuccess;

    public OwnershipTransferScreen(
            BlockPos pos, Screen parent, String ownerDisplay, boolean canRequest,
            List<WorldObjectTransferInfo> activeTransfers) {
        super(Component.literal("ABS 所有権移転"));
        this.pos = pos;
        this.parent = parent;
        this.ownerDisplay = ownerDisplay;
        this.canRequest = canRequest;
        this.activeTransfers = List.copyOf(activeTransfers);
    }

    @Override
    protected void init() {
        int left = (width - 320) / 2;
        int top = Math.max(8, (height - 252) / 2);
        addRenderableWidget(CycleButton.<TargetKind>builder(OwnershipTransferScreen::targetKindName)
                .withValues(TargetKind.values()).withInitialValue(targetKind)
                .create(left, top + 48, 320, 20, Component.literal("移転先"),
                        (button, value) -> targetKind = value));
        target = new EditBox(font, left, top + 72, 320, 20, Component.literal("移転先ID"));
        target.setMaxLength(128);
        target.setHint(Component.literal("Personal: オンラインのプレイヤー名 / Organization: 組織ID"));
        addRenderableWidget(target);
        requestButton = Button.builder(Component.literal("移転を依頼"), button ->
                        send("REQUEST", targetKind.name(), target.getValue()))
                .bounds(left, top + 96, 130, 20).build();
        requestButton.active = canRequest && activeTransfers.isEmpty();
        addRenderableWidget(requestButton);

        requestId = new EditBox(font, left, top + 141, 265, 20, Component.literal("Request ID"));
        requestId.setMaxLength(36);
        requestId.setHint(Component.literal("未完了の移転リクエストはありません"));
        requestId.setEditable(false);
        WorldObjectTransferInfo active = activeTransfer();
        if (active != null) {
            requestId.setValue(active.requestId());
            if (status.getString().isBlank()) {
                status = Component.literal(actionSummary(active));
            }
        }
        addRenderableWidget(requestId);
        addRenderableWidget(Button.builder(Component.literal("コピー"), button -> {
                    if (!requestId.getValue().isBlank()) {
                        Minecraft.getInstance().keyboardHandler.setClipboard(requestId.getValue());
                    }
                }).bounds(left + 269, top + 141, 51, 20).build());
        reason = new EditBox(font, left, top + 165, 230, 20, Component.literal("拒否理由"));
        reason.setMaxLength(128);
        reason.setHint(Component.literal("拒否する場合の理由（任意）"));
        addRenderableWidget(reason);
        rejectButton = Button.builder(Component.literal("拒否"), button ->
                        send("REJECT", requestId.getValue(), reason.getValue()))
                .bounds(left + 234, top + 165, 86, 20).build();
        rejectButton.active = active != null && active.canReject();
        addRenderableWidget(rejectButton);
        acceptButton = Button.builder(Component.literal("承認"), button ->
                        send("ACCEPT", requestId.getValue(), ""))
                .bounds(left, top + 189, 100, 20).build();
        acceptButton.active = active != null && active.canAccept();
        addRenderableWidget(acceptButton);
        cancelButton = Button.builder(Component.literal("取消"), button ->
                        send("CANCEL", requestId.getValue(), ""))
                .bounds(left + 110, top + 189, 100, 20).build();
        cancelButton.active = active != null && active.canCancel();
        addRenderableWidget(cancelButton);
        addRenderableWidget(Button.builder(Component.literal("戻る"), button -> onClose())
                .bounds(left + 220, top + 189, 100, 20).build());
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        int left = (width - 320) / 2;
        int top = Math.max(8, (height - 252) / 2);
        graphics.drawCenteredString(font, title, width / 2, top, 0xFFFFFF);
        graphics.drawCenteredString(font, Component.literal("現在の所有者: " + ownerDisplay),
                width / 2, top + 14, 0xA0A0A0);
        graphics.drawString(font, Component.literal("新しい所有権移転を依頼"),
                left + 4, top + 30, 0xFFFFFF);
        graphics.fill(left, top + 42, left + 320, top + 43, 0xFF606060);
        graphics.drawString(font, Component.literal("未完了の移転リクエストを処理"),
                left + 4, top + 123, 0xFFFFFF);
        graphics.fill(left, top + 135, left + 320, top + 136, 0xFF606060);
        WorldObjectTransferInfo active = activeTransfer();
        if (active != null) {
            graphics.drawString(font, Component.literal("移転: " + active.sourceDisplay()
                    + " → " + active.targetDisplay()), left + 4, top + 214, 0xA0A0A0);
            graphics.drawString(font, Component.literal("承認待ち: " + active.targetDisplay()
                    + " / 期限: " + active.expiresAtDisplay()), left + 4, top + 225, 0xFFFF80);
        }
        super.render(graphics, mouseX, mouseY, partialTick);
        if (!status.getString().isBlank()) {
            graphics.drawCenteredString(font, status, width / 2, top + 239,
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
        status = Component.literal("サーバーの応答を待っています…");
        lastSuccess = false;
        setOperationButtonsActive(false);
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
        if (success && returnedCopyValue != null && !returnedCopyValue.isBlank()) {
            requestId.setValue(returnedCopyValue);
        }
        if (!success) refreshOperationButtons();
    }

    @Override
    public void onWorldObjectAccess(WorldObjectAccessInfo access) {
        ownerDisplay = access.ownerDisplay();
        canRequest = access.canTransfer();
        activeTransfers = List.copyOf(access.activeTransfers());
        if (parent instanceof WorldObjectOperationScreen screen) {
            screen.onWorldObjectAccess(access);
        }
        rebuildWidgets();
    }

    @Override
    public void onClose() {
        Minecraft.getInstance().setScreen(parent);
    }

    private WorldObjectTransferInfo activeTransfer() {
        return activeTransfers.isEmpty() ? null : activeTransfers.get(0);
    }

    private static Component targetKindName(TargetKind kind) {
        return Component.literal(switch (kind) {
            case PERSONAL -> "プレイヤー";
            case ORGANIZATION -> "組織";
            case PUBLIC -> "Public";
        });
    }

    private static String actionSummary(WorldObjectTransferInfo transfer) {
        if (transfer.canAccept()) return "あなたの承認を待っています。承認または拒否できます。";
        if (transfer.canCancel()) return "相手の承認待ちです。必要なら申請を取り消せます。";
        return "この移転は確認のみ可能です。操作権限はありません。";
    }

    private void refreshOperationButtons() {
        WorldObjectTransferInfo active = activeTransfer();
        if (requestButton != null) requestButton.active = canRequest && active == null;
        if (acceptButton != null) acceptButton.active = active != null && active.canAccept();
        if (rejectButton != null) rejectButton.active = active != null && active.canReject();
        if (cancelButton != null) cancelButton.active = active != null && active.canCancel();
    }

    private void setOperationButtonsActive(boolean active) {
        if (requestButton != null) requestButton.active = active;
        if (acceptButton != null) acceptButton.active = active;
        if (rejectButton != null) rejectButton.active = active;
        if (cancelButton != null) cancelButton.active = active;
    }
}
