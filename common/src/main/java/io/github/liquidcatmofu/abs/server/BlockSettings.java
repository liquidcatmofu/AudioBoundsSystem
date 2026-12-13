package io.github.liquidcatmofu.abs.server;

import io.github.liquidcatmofu.abs.authorization.*;
import io.github.liquidcatmofu.abs.blockentity.AudioControllerBlockEntity;
import io.github.liquidcatmofu.abs.blockentity.SpeakerBlockEntity;
import io.github.liquidcatmofu.abs.library.BlockLibrary;
import io.github.liquidcatmofu.abs.library.LibraryAccess;
import io.github.liquidcatmofu.abs.library.LibraryRef;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static io.github.liquidcatmofu.abs.authorization.SpeechPermission.*;

/** Server-thread save boundary shared by packets and the authenticated Web adapter. */
public final class BlockSettings {
    private BlockSettings() {}

    private static boolean save(ServerPlayer player, Consumer<BlockLibrary> operation) {
        try {
            return BlockLibrary.locked(player.getUUID(), player.serverLevel().getServer().getPlayerList()
                    .isOp(player.getGameProfile()), access -> {
                operation.accept(access);
                return true;
            });
        } catch (LibraryAccess.Denied e) {
            return false;
        }
    }

    public static boolean speaker(ServerPlayer player, SpeakerBlockEntity speaker, String ref, Consumer<String> commit) {
        return save(player, access -> {
            var identity = speaker.getWorldObjectIdentity();
            if (!WorldObjectAccess.can(player, identity, WORLD_OBJECT_CONFIGURE)
                    || ref == null || !ref.equals(ref.trim())) throw new LibraryAccess.Denied();
            String name = "";
            if (LibraryRef.isLibRef(ref)) {
                if (identity == null || !speaker.ownershipReady()) throw new LibraryAccess.Denied();
                name = access.audio(ref, identity.owner()).name();
            }
            commit.accept(name);
        });
    }

    public static boolean controller(ServerPlayer player, AudioControllerBlockEntity controller,
                                     List<BlockPos> offsets, Map<Integer, List<String>> queues, Runnable commit) {
        if (!(controller.getLevel() instanceof ServerLevel level)) return false;
        return save(player, access -> {
            var identity = controller.getWorldObjectIdentity();
            if (!WorldObjectAccess.can(player, identity, WORLD_OBJECT_CONFIGURE)) throw new LibraryAccess.Denied();
            boolean changed = !offsets.equals(controller.getTargetSpeakerOffsets());
            boolean library = queues.values().stream().flatMap(List::stream)
                    .anyMatch(ref -> LibraryRef.isLibRef(ref.trim()));
            if ((changed || library) && (identity == null || !controller.ownershipReady())) throw new LibraryAccess.Denied();
            List<WorldObjectOwner> targets = new ArrayList<>();
            if (changed || library) {
                if (changed && !offsets.isEmpty() && !WorldObjectAccess.can(player, identity, WORLD_OBJECT_LINK))
                    throw new LibraryAccess.Denied();
                for (var offset : offsets) {
                    BlockPos pos = controller.getBlockPos().offset(offset);
                    if (!level.hasChunkAt(pos) || !(level.getBlockEntity(pos) instanceof SpeakerBlockEntity speaker)
                            || !speaker.ownershipReady() || speaker.getWorldObjectIdentity() == null
                            || !WorldObjectAccessPolicy.linkOwnersCompatible(identity.owner(), speaker.getWorldObjectIdentity().owner())
                            || changed && !WorldObjectAccess.can(player, speaker.getWorldObjectIdentity(), WORLD_OBJECT_LINK))
                        throw new LibraryAccess.Denied();
                    targets.add(speaker.getWorldObjectIdentity().owner());
                }
            }
            if (library) {
                for (var queue : queues.values())
                    for (String ref : queue) access.checkQueue(ref, identity.owner(), targets);
            }
            commit.run();
        });
    }
}
