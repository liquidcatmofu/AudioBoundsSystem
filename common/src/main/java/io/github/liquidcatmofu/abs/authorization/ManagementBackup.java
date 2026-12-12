package io.github.liquidcatmofu.abs.authorization;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.List;
import java.util.UUID;

/** Called only while opening a v1 world, before any server-side writers start. */
final class ManagementBackup {
    private ManagementBackup() {}

    static void capture(Path world) throws IOException {
        Path base = world.resolve("abs_pre_v2");
        if (Files.isSymbolicLink(base)) throw new IOException("Unsafe backup directory");
        Files.createDirectories(base);
        Path backup = Files.createDirectory(base.resolve(UUID.randomUUID().toString()));
        for (String name : List.of("abs_speech", "abs_library", "abs_library_retired", "abs_cache")) {
            Path source = world.resolve(name);
            if (Files.notExists(source, LinkOption.NOFOLLOW_LINKS)) continue;
            Files.walkFileTree(source, new SimpleFileVisitor<>() {
                private Path destination(Path path) {
                    return backup.resolve(world.relativize(path));
                }

                @Override public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                    Files.createDirectory(destination(dir));
                    return FileVisitResult.CONTINUE;
                }

                @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                    if (!attrs.isRegularFile()) throw new IOException("Unsupported backup entry " + file);
                    Files.copy(file, destination(file));
                    return FileVisitResult.CONTINUE;
                }
            });
        }
        Files.createFile(backup.resolve("COMPLETE"));
    }
}
