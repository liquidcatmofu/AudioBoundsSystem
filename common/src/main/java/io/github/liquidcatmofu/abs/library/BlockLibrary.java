package io.github.liquidcatmofu.abs.library;

import io.github.liquidcatmofu.abs.audio.AudioContent;
import io.github.liquidcatmofu.abs.authorization.ManagementState;
import io.github.liquidcatmofu.abs.authorization.WorldObjectAccessPolicy;
import io.github.liquidcatmofu.abs.authorization.WorldObjectOwner;

import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

import static io.github.liquidcatmofu.abs.library.FolderAccess.Permission.READ;

/** One authorization boundary for configuration, queue expansion, starts and new deliveries. */
public final class BlockLibrary {
    public record Media(Path path, String hash, String name) {}
    public record Track(String ref, String sequence, int index) {
        public Track(String ref) { this(ref, null, -1); }
    }

    private final LibraryAccess.View view;
    private final boolean configuring;

    private BlockLibrary(UUID setter, boolean operator) {
        view = LibraryAccess.snapshot(setter, operator);
        configuring = setter != null;
    }

    public static <T> T locked(UUID setter, boolean operator, Function<BlockLibrary, T> action) {
        synchronized (ManagementState.class) {
            synchronized (ABSLibrary.class) {
                return action.apply(new BlockLibrary(setter, operator));
            }
        }
    }

    private String[] require(String ref, WorldObjectOwner owner) {
        if (!ABSLibrary.isPublished() || !LibraryRef.isLibRef(ref)) throw new LibraryAccess.Denied();
        String[] parts = ref.substring(LibraryRef.PREFIX.length()).split("/", -1);
        if (parts.length != 3 || !ABSLibrary.isSafeId(parts[2])) throw new LibraryAccess.Denied();
        var folder = configuring ? view.require(parts[0], READ).folder() : view.checked(parts[0]);
        if (!FolderAccess.execution(folder, owner, view.directory()).allows(READ)) throw new LibraryAccess.Denied();
        return parts;
    }

    private SequenceEntry sequence(String ref, WorldObjectOwner owner) {
        var parts = require(ref, owner);
        if (!parts[1].equals("sequence")) throw new LibraryAccess.Denied();
        var entry = LibrarySequence.load(parts[0], parts[2]).orElseThrow(LibraryAccess.Denied::new);
        if (entry.steps == null) throw new LibraryAccess.Denied();
        return entry;
    }

    /** Validate all steps before admitting a sequence, and each selected step again when due. */
    public SequenceEntry expand(String ref, WorldObjectOwner controller, List<WorldObjectOwner> targets) {
        var entry = sequence(ref, controller);
        for (var step : entry.steps) {
            if (step == null || step.audioRef == null || step.delayTicks < 0) throw new LibraryAccess.Denied();
            checkTargets(step.audioRef, controller, targets);
        }
        return entry;
    }

    public void checkQueue(String ref, WorldObjectOwner controller, List<WorldObjectOwner> targets) {
        if (ref == null || !ref.equals(ref.trim())) throw new LibraryAccess.Denied();
        if (!LibraryRef.isLibRef(ref)) return;
        if (ref.contains("/sequence/")) expand(ref, controller, targets);
        else checkTargets(ref, controller, targets);
    }

    private void checkTargets(String ref, WorldObjectOwner controller, List<WorldObjectOwner> targets) {
        audio(ref, controller);
        for (var target : targets) {
            if (!WorldObjectAccessPolicy.linkOwnersCompatible(controller, target)) throw new LibraryAccess.Denied();
            require(ref, target);
        }
    }

    public Media resolve(Track track, WorldObjectOwner controller, WorldObjectOwner speaker) {
        if (controller != null) {
            if (!WorldObjectAccessPolicy.linkOwnersCompatible(controller, speaker)) throw new LibraryAccess.Denied();
            if (track.sequence() != null) {
                var steps = sequence(track.sequence(), controller).steps;
                int index = track.index();
                if (index < 0 || index >= steps.size() || steps.get(index) == null
                        || !java.util.Objects.equals(track.ref(), steps.get(index).audioRef))
                    throw new LibraryAccess.Denied();
            }
            require(track.ref(), controller);
        } else if (track.sequence() != null) throw new LibraryAccess.Denied();
        return audio(track.ref(), speaker);
    }

    public Media audio(String ref, WorldObjectOwner owner) {
        String[] parts = require(ref, owner);
        Media media = switch (parts[1]) {
            case "audio" -> LibraryAudio.load(parts[0], parts[2]).flatMap(e -> LibraryAudio.cacheFilePath(e)
                    .map(path -> new Media(path, e.contentHash, e.displayName))).orElseThrow(LibraryAccess.Denied::new);
            case "tts" -> LibraryTts.load(parts[0], parts[2]).flatMap(e -> LibraryTts.cacheFilePath(e)
                    .map(path -> new Media(path, e.contentHash, e.displayName))).orElseThrow(LibraryAccess.Denied::new);
            default -> throw new LibraryAccess.Denied();
        };
        if (!AudioContent.isSha256(media.hash()) || !Files.isRegularFile(media.path(), LinkOption.NOFOLLOW_LINKS)
                || !AudioContent.hasOggHeader(media.path())) throw new LibraryAccess.Denied();
        return media;
    }
}
