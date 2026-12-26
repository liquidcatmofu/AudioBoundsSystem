package io.github.liquidcatmofu.abs.config;

import com.electronwill.nightconfig.core.file.CommentedFileConfig;
import io.github.liquidcatmofu.abs.AudioBoundsSystem;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

public final class WorldOwnershipConfig {
    public static final String FILE_NAME = "abs-authorization.toml";
    private static final long MAX_CONFIG_BYTES = 64L * 1024L;
    private static final Values DEFAULTS = new Values(false, DefaultPlacementOwner.PERSONAL, true);

    private static volatile Values current = DEFAULTS;

    private WorldOwnershipConfig() {}

    public static synchronized void load(Path worldRoot) {
        if (worldRoot == null) throw new IllegalArgumentException("world root is required");
        Path path = worldRoot.resolve("serverconfig").resolve(FILE_NAME);
        try {
            Files.createDirectories(path.getParent());
            if (Files.isSymbolicLink(path)) {
                throw new IOException("ownership config must not be a symbolic link");
            }
            if (Files.exists(path) && Files.size(path) > MAX_CONFIG_BYTES) {
                throw new IOException("ownership config exceeds 64 KiB");
            }
            try (CommentedFileConfig config = CommentedFileConfig.builder(path)
                    .sync().preserveInsertionOrder().build()) {
                if (Files.exists(path)) config.load();
                boolean publicRequiresOp = readBoolean(config,
                        "ownership.public_requires_op",
                        DEFAULTS.publicOwnershipRequiresOperator());
                DefaultPlacementOwner defaultOwner = readDefaultOwner(config,
                        "ownership.default_placement_owner",
                        DEFAULTS.defaultPlacementOwner());
                boolean allowEditOthers = readBoolean(config,
                        "editing.allow_edit_others",
                        DEFAULTS.allowEditOthers());
                config.set("ownership.public_requires_op", publicRequiresOp);
                config.setComment("ownership.public_requires_op",
                        "When true, only Minecraft operators may place or operate Public world objects.");
                config.set("ownership.default_placement_owner", defaultOwner.name());
                config.setComment("ownership.default_placement_owner",
                        "Owner used before a player selects a scope: PERSONAL or PUBLIC.");
                config.set("editing.allow_edit_others", allowEditOthers);
                config.setComment("editing.allow_edit_others",
                        "ABS standard-mode setting: when true, authenticated players may edit each other's resources and objects. Has no effect when the ABS Permissions addon is active.");
                config.save();
                current = new Values(publicRequiresOp, defaultOwner, allowEditOthers);
            }
            if (current.publicOwnershipRequiresOperator()
                    && current.defaultPlacementOwner() == DefaultPlacementOwner.PUBLIC) {
                AudioBoundsSystem.LOGGER.warn(
                        "ABS: Public is the default placement owner but Public placement requires OP; non-OP players will default to Personal");
            }
            AudioBoundsSystem.LOGGER.info(
                    "ABS: ownership config loaded (publicRequiresOp={}, defaultOwner={}, allowEditOthers={})",
                    current.publicOwnershipRequiresOperator(), current.defaultPlacementOwner(),
                    current.allowEditOthers());
        } catch (IOException | RuntimeException exception) {
            current = DEFAULTS;
            AudioBoundsSystem.LOGGER.error(
                    "ABS: failed to load {}; using defaults (Public allowed, Personal default)",
                    path, exception);
        }
    }

    public static synchronized void reset() {
        current = DEFAULTS;
    }

    public static boolean publicOwnershipRequiresOperator() {
        return current.publicOwnershipRequiresOperator();
    }

    public static DefaultPlacementOwner defaultPlacementOwner() {
        return current.defaultPlacementOwner();
    }

    /** ABS standard-mode editing policy. The Permissions addon never uses this setting. */
    public static boolean allowEditOthers() {
        return current.allowEditOthers();
    }

    public static DefaultPlacementOwner effectiveDefaultPlacementOwner(boolean operator) {
        if (current.defaultPlacementOwner() == DefaultPlacementOwner.PUBLIC
                && current.publicOwnershipRequiresOperator() && !operator) {
            return DefaultPlacementOwner.PERSONAL;
        }
        return current.defaultPlacementOwner();
    }

    private static boolean readBoolean(
            CommentedFileConfig config, String key, boolean fallback) {
        Object value = config.get(key);
        return value instanceof Boolean bool ? bool : fallback;
    }

    private static DefaultPlacementOwner readDefaultOwner(
            CommentedFileConfig config, String key, DefaultPlacementOwner fallback) {
        Object value = config.get(key);
        if (!(value instanceof String text)) return fallback;
        try {
            return DefaultPlacementOwner.valueOf(text.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            return fallback;
        }
    }

    public enum DefaultPlacementOwner {
        PERSONAL,
        PUBLIC
    }

    private record Values(
            boolean publicOwnershipRequiresOperator,
            DefaultPlacementOwner defaultPlacementOwner,
            boolean allowEditOthers
    ) {}
}
