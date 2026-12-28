package io.github.casjur.distantships.server.record;

import io.github.casjur.distantships.DistantShips;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;
import net.minecraft.Util;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;

/** The files that a {@link SubLevelStore} is saved in. Writes them on another thread, in the order of the calls. */
final class SubLevelFiles {
    private static final String EXTENSION = ".dat";

    /** An empty file that exists if the files of Sable were read. */
    private static final String EXISTING_READ = "existing_read";

    private final Path folder;
    /** Only used while writing. */
    private boolean hasFailed;
    private CompletableFuture<Void> lastWrite = CompletableFuture.completedFuture(null);

    SubLevelFiles(Path folder) {
        this.folder = folder;
    }

    /** Reads all files, and waits for that. A file that cannot be read is set aside. */
    Map<String, List<SavedSubLevel>> readAll() {
        if (!Files.isDirectory(folder)) {
            return Map.of();
        }
        Map<String, CompletableFuture<List<SavedSubLevel>>> reads = new HashMap<>();
        try (Stream<Path> paths = Files.list(folder)) {
            paths.filter(path -> path.toString().endsWith(EXTENSION)).forEach(path -> {
                String fileName = path.getFileName().toString();
                reads.put(fileName.substring(0, fileName.length() - EXTENSION.length()),
                        CompletableFuture.supplyAsync(() -> read(path), Util.ioPool()));
            });
        } catch (IOException e) {
            DistantShips.LOGGER.error("Could not list the files in {}", folder, e);
        }
        Map<String, List<SavedSubLevel>> files = new HashMap<>();
        reads.forEach((name, read) -> files.put(name, read.join()));
        return files;
    }

    private List<SavedSubLevel> read(Path path) {
        try {
            CompoundTag tag = NbtIo.readCompressed(path, NbtAccounter.unlimitedHeap());
            List<SavedSubLevel> subLevels = new ArrayList<>();
            for (Tag entry : tag.getList("sub_levels", Tag.TAG_COMPOUND)) {
                try {
                    subLevels.add(SavedSubLevel.fromTag((CompoundTag) entry));
                } catch (RuntimeException e) {
                    DistantShips.LOGGER.error("Could not read a sub-level in {}", path, e);
                    Files.deleteIfExists(folder.resolve(EXISTING_READ));
                }
            }
            return subLevels;
        } catch (IOException | RuntimeException e) {
            DistantShips.LOGGER.error("Could not read {}, so its sub-levels are read from the files of Sable", path, e);
            try {
                Files.move(path, path.resolveSibling(path.getFileName() + ".broken"),
                        StandardCopyOption.REPLACE_EXISTING);
                Files.deleteIfExists(folder.resolve(EXISTING_READ));
            } catch (IOException moveError) {
                DistantShips.LOGGER.error("Could not rename {}", path, moveError);
            }
            return List.of();
        }
    }

    /**
     * Replaces a file, or deletes it if there is nothing to save.
     *
     * @param onError called on another thread if that fails
     */
    void write(String name, List<SavedSubLevel> subLevels, Runnable onError) {
        lastWrite = lastWrite.thenRunAsync(() -> {
            try {
                writeNow(name, subLevels);
            } catch (IOException | RuntimeException e) {
                DistantShips.LOGGER.error("Could not save sub-levels to {}", folder.resolve(name + EXTENSION), e);
                hasFailed = true;
                onError.run();
            }
        }, Util.ioPool());
    }

    private void writeNow(String name, List<SavedSubLevel> subLevels) throws IOException {
        Path path = folder.resolve(name + EXTENSION);
        if (subLevels.isEmpty()) {
            Files.deleteIfExists(path);
            return;
        }
        ListTag list = new ListTag();
        subLevels.forEach(subLevel -> list.add(subLevel.toTag()));
        CompoundTag tag = new CompoundTag();
        tag.put("sub_levels", list);

        // After a crash, there is either the complete old file or the complete new one.
        Files.createDirectories(folder);
        Path temporary = folder.resolve(name + ".tmp");
        NbtIo.writeCompressed(tag, temporary);
        Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING);
    }

    /** Whether {@link ExistingSubLevels} was finished before. */
    boolean isExistingRead() {
        return Files.exists(folder.resolve(EXISTING_READ));
    }

    /** Remembers that, after everything else that still has to be written. If that fails, they are read again. */
    void setExistingRead() {
        lastWrite = lastWrite.thenRunAsync(() -> {
            if (hasFailed) {
                return;
            }
            try {
                Files.createDirectories(folder);
                Files.write(folder.resolve(EXISTING_READ), new byte[0]);
            } catch (IOException e) {
                DistantShips.LOGGER.error("Could not write to {}, so the files of Sable will be read again", folder, e);
            }
        }, Util.ioPool());
    }

    void waitForWrites() {
        lastWrite.join();
    }
}
