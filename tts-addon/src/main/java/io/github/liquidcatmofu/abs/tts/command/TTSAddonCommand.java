package io.github.liquidcatmofu.abs.tts.command;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.context.CommandContext;
import dev.architectury.event.events.common.CommandRegistrationEvent;
import io.github.liquidcatmofu.abs.tts.TTSAddon;
import io.github.liquidcatmofu.abs.tts.TTSProviderRegistry;
import io.github.liquidcatmofu.abs.tts.api.TTSProvider;
import io.github.liquidcatmofu.abs.tts.cache.TTSAudioCache;
import io.github.liquidcatmofu.abs.authorization.SpeechAccessHandle;
import io.github.liquidcatmofu.abs.authorization.SpeechActorRef;
import io.github.liquidcatmofu.abs.authorization.SpeechActorType;
import io.github.liquidcatmofu.abs.authorization.SpeechAuthorizationService;
import io.github.liquidcatmofu.abs.authorization.SpeechAuthorizationServiceRegistry;
import io.github.liquidcatmofu.abs.authorization.SpeechAuthorizationScope;
import io.github.liquidcatmofu.abs.authorization.SpeechScope;
import io.github.liquidcatmofu.abs.speech.CachePolicy;
import io.github.liquidcatmofu.abs.speech.ResolutionPolicy;
import io.github.liquidcatmofu.abs.speech.RuntimeTtsService;
import io.github.liquidcatmofu.abs.speech.RuntimeTtsServiceRegistry;
import io.github.liquidcatmofu.abs.speech.SpeechPriority;
import io.github.liquidcatmofu.abs.speech.SpeechRequest;
import io.github.liquidcatmofu.abs.speech.SpeechRequestId;
import io.github.liquidcatmofu.abs.speech.SpokenContent;
import io.github.liquidcatmofu.abs.speech.VoiceProfileId;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.Style;
import net.minecraft.server.level.ServerPlayer;

import java.util.Map;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.time.Instant;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;

public final class TTSAddonCommand {
    private TTSAddonCommand() {}

    public static void register() {
        CommandRegistrationEvent.EVENT.register((dispatcher, registryAccess, selection) ->
            dispatcher.register(
                Commands.literal("abstts")
                    .requires(src -> src.hasPermission(2))
                    .then(Commands.literal("synth")
                        .then(Commands.argument("speakerId", StringArgumentType.word())
                            .then(Commands.argument("text", StringArgumentType.greedyString())
                                .executes(TTSAddonCommand::executeSynth))))
                    .then(Commands.literal("check")
                        .executes(TTSAddonCommand::executeCheck))
                    .then(Commands.literal("provider")
                        .then(Commands.literal("list")
                            .executes(TTSAddonCommand::executeProviderList))
                        .then(Commands.literal("set")
                            .then(Commands.argument("id", StringArgumentType.word())
                                .executes(TTSAddonCommand::executeProviderSet))))
                    .then(Commands.literal("runtime")
                        .then(Commands.literal("prepare")
                            .then(Commands.argument("voiceProfile", StringArgumentType.string())
                                .then(Commands.argument("deadlineSeconds", IntegerArgumentType.integer(1, 3600))
                                    .then(Commands.argument("text", StringArgumentType.greedyString())
                                        .executes(TTSAddonCommand::executeRuntimePrepare)))))
                        .then(Commands.literal("availability")
                            .then(Commands.argument("voiceProfile", StringArgumentType.string())
                                .then(Commands.argument("deadlineSeconds", IntegerArgumentType.integer(1, 3600))
                                    .then(Commands.argument("text", StringArgumentType.greedyString())
                                        .executes(TTSAddonCommand::executeRuntimeAvailability)))))
                        .then(Commands.literal("cancel")
                            .then(Commands.argument("requestId", StringArgumentType.word())
                                .executes(TTSAddonCommand::executeRuntimeCancel))))
            )
        );
    }

    private static int executeSynth(CommandContext<CommandSourceStack> ctx) {
        String speakerId = StringArgumentType.getString(ctx, "speakerId");
        String text = StringArgumentType.getString(ctx, "text");
        CommandSourceStack source = ctx.getSource();

        TTSProvider provider = TTSProviderRegistry.getActive();
        if (provider == null) {
            source.sendFailure(Component.literal("[ABS TTS] プロバイダーが登録されていません。"));
            return 0;
        }

        source.sendSuccess(
            () -> Component.literal("[ABS TTS] 合成開始: provider=" + provider.getId()
                + " speaker=" + speakerId + " / " + text),
            false
        );

        CompletableFuture.supplyAsync(() -> {
            try {
                byte[] ogg = provider.synthesizeToOgg(text, speakerId, Map.of());
                return TTSAudioCache.save(ogg, speakerId, text);
            } catch (Exception e) {
                TTSAddon.LOGGER.error("ABS TTS: synthesis failed", e);
                return null;
            }
        }).thenAccept(cacheFile -> {
            if (cacheFile == null) {
                source.sendFailure(Component.literal("[ABS TTS] 合成失敗。ログを確認してください。"));
                return;
            }
            source.sendSuccess(
                () -> Component.literal("[ABS TTS] 合成完了: " + cacheFile
                    + "  → SpeakerBlock の audioFile にこのパスを設定してください。"),
                false
            );
        });

        return Command.SINGLE_SUCCESS;
    }

    private static int executeCheck(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        TTSProvider provider = TTSProviderRegistry.getActive();
        if (provider == null) {
            source.sendFailure(Component.literal("[ABS TTS] プロバイダーが登録されていません。"));
            return 0;
        }
        boolean available = provider.isAvailable();
        if (available) {
            source.sendSuccess(
                () -> Component.literal("[ABS TTS] " + provider.getId() + " 接続OK"),
                false
            );
        } else {
            source.sendFailure(Component.literal(
                "[ABS TTS] " + provider.getId() + " に接続できません。エンジンを起動してください。"
            ));
        }
        return available ? Command.SINGLE_SUCCESS : 0;
    }

    private static int executeProviderList(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        String active = TTSProviderRegistry.getActiveId();
        String list = TTSProviderRegistry.getAll().stream()
                .map(p -> (p.getId().equals(active) ? "* " : "  ") + p.getId())
                .collect(Collectors.joining("\n"));
        source.sendSuccess(() -> Component.literal("[ABS TTS] 登録済みプロバイダー:\n" + list), false);
        return Command.SINGLE_SUCCESS;
    }

    private static int executeProviderSet(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        String id = StringArgumentType.getString(ctx, "id");
        if (!TTSProviderRegistry.setActive(id)) {
            source.sendFailure(Component.literal("[ABS TTS] プロバイダー '" + id + "' が見つかりません。"));
            return 0;
        }
        source.sendSuccess(() -> Component.literal("[ABS TTS] アクティブプロバイダーを '" + id + "' に変更しました。"), false);
        return Command.SINGLE_SUCCESS;
    }

    private static int executeRuntimePrepare(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        RuntimeTtsService service = RuntimeTtsServiceRegistry.get().orElse(null);
        if (service == null) {
            source.sendFailure(Component.literal("[ABS TTS] Runtime Speech service が利用できません。"));
            return 0;
        }

        SpeechRequest request;
        try {
            request = runtimeRequest(ctx);
        } catch (IllegalArgumentException e) {
            source.sendFailure(Component.literal("[ABS TTS] Runtime request が不正です: " + e.getMessage()));
            return 0;
        }
        source.sendSuccess(() -> Component.literal("[ABS TTS] Runtime prepare開始: requestId=")
                .append(copyableRequestId(request.id()))
                .append(Component.literal(" profile=" + request.voiceProfile()
                        + " requiredBy=" + request.requiredBy())), false);

        SpeechAccessHandle access = runtimeOperatorAccess(source);
        service.prepare(access, request).whenComplete((result, error) ->
                source.getServer().execute(() -> {
                    if (error != null) {
                        if (isCancellation(error)) {
                            source.sendSuccess(() -> Component.literal(
                                            "[ABS TTS] Runtime prepareキャンセル: requestId=")
                                    .append(copyableRequestId(request.id())), false);
                            return;
                        }
                        source.sendFailure(Component.literal(
                                "[ABS TTS] Runtime prepare失敗: requestId=" + request.id()
                                        + " error=" + rootMessage(error)));
                        return;
                    }
                    String assets = result.speech()
                            .map(speech -> speech.segments().stream()
                                    .map(segment -> segment.audioAssetId())
                                    .collect(Collectors.joining(",")))
                            .filter(value -> !value.isBlank())
                            .orElse("none");
                    String diagnostics = result.diagnostics().stream()
                            .map(diagnostic -> diagnostic.code())
                            .collect(Collectors.joining(","));
                    source.sendSuccess(() -> Component.literal(
                                    "[ABS TTS] Runtime prepare完了: requestId=")
                            .append(copyableRequestId(request.id()))
                            .append(Component.literal(" method=" + result.method()
                                    + " metDeadline=" + result.metDeadline()
                                    + " assets=" + assets
                                    + " diagnostics=" + (diagnostics.isBlank() ? "none" : diagnostics))), false);
                }));
        return Command.SINGLE_SUCCESS;
    }

    private static int executeRuntimeAvailability(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        RuntimeTtsService service = RuntimeTtsServiceRegistry.get().orElse(null);
        if (service == null) {
            source.sendFailure(Component.literal("[ABS TTS] Runtime Speech service が利用できません。"));
            return 0;
        }
        try {
            var availability = service.checkAvailability(
                    runtimeOperatorAccess(source), runtimeRequest(ctx));
            String methods = availability.availableMethods().stream()
                    .map(Enum::name).sorted().collect(Collectors.joining(","));
            String diagnostics = availability.diagnostics().stream()
                    .map(diagnostic -> diagnostic.code()).collect(Collectors.joining(","));
            source.sendSuccess(() -> Component.literal(
                    "[ABS TTS] Runtime availability: status=" + availability.status()
                            + " methods=" + (methods.isBlank() ? "none" : methods)
                            + " estimatedReadyAt=" + availability.estimatedReadyAt().map(Instant::toString).orElse("unknown")
                            + " diagnostics=" + (diagnostics.isBlank() ? "none" : diagnostics)), false);
            return Command.SINGLE_SUCCESS;
        } catch (IllegalArgumentException e) {
            source.sendFailure(Component.literal("[ABS TTS] Runtime request が不正です: " + e.getMessage()));
            return 0;
        }
    }

    private static int executeRuntimeCancel(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        RuntimeTtsService service = RuntimeTtsServiceRegistry.get().orElse(null);
        if (service == null) {
            source.sendFailure(Component.literal("[ABS TTS] Runtime Speech service が利用できません。"));
            return 0;
        }
        try {
            SpeechRequestId id = new SpeechRequestId(
                    UUID.fromString(StringArgumentType.getString(ctx, "requestId")));
            service.cancel(runtimeOperatorAccess(source), id);
            source.sendSuccess(() -> Component.literal(
                            "[ABS TTS] Runtime cancel要求を受け付けました: requestId=")
                    .append(copyableRequestId(id)), false);
            return Command.SINGLE_SUCCESS;
        } catch (IllegalArgumentException e) {
            source.sendFailure(Component.literal("[ABS TTS] requestId がUUIDではありません。"));
            return 0;
        }
    }

    private static SpeechRequest runtimeRequest(CommandContext<CommandSourceStack> ctx) {
        String profile = StringArgumentType.getString(ctx, "voiceProfile");
        int deadlineSeconds = IntegerArgumentType.getInteger(ctx, "deadlineSeconds");
        String text = StringArgumentType.getString(ctx, "text");
        return new SpeechRequest(
                SpeechRequestId.random(), new VoiceProfileId(profile),
                new SpokenContent(text, text, Locale.JAPAN, List.of()),
                SpeechPriority.NORMAL_ANNOUNCEMENT,
                Instant.now().plusSeconds(deadlineSeconds),
                CachePolicy.USE_OR_CREATE,
                ResolutionPolicy.standard());
    }

    private static SpeechAccessHandle runtimeOperatorAccess(CommandSourceStack source) {
        SpeechAuthorizationService authorization = SpeechAuthorizationServiceRegistry.get().orElseThrow(() ->
                new IllegalStateException("speech authorization service is not registered"));
        SpeechActorRef actor = source.getEntity() instanceof ServerPlayer player
                ? SpeechActorRef.player(player.getUUID())
                : new SpeechActorRef(SpeechActorType.SYSTEM, "minecraft-command", source.getTextName());
        return authorization.issueOperatorHandle(actor,
                new SpeechAuthorizationScope(SpeechScope.publicScope()), Instant.now());
    }

    private static String rootMessage(Throwable error) {
        Throwable root = error;
        while (root.getCause() != null) root = root.getCause();
        String message = root.getMessage();
        return root.getClass().getSimpleName() + (message == null ? "" : ": " + message);
    }

    private static boolean isCancellation(Throwable error) {
        Throwable current = error;
        while (current != null) {
            if (current instanceof CancellationException) return true;
            current = current.getCause();
        }
        return false;
    }

    private static Component copyableRequestId(SpeechRequestId id) {
        String value = id.toString();
        return Component.literal(value).setStyle(Style.EMPTY
                .withColor(0x55FFFF)
                .withUnderlined(true)
                .withClickEvent(new ClickEvent(ClickEvent.Action.COPY_TO_CLIPBOARD, value))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                        Component.literal("クリックしてrequestIdをコピー"))));
    }
}
