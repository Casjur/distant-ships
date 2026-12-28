package io.github.casjur.distantships.client;

import io.github.casjur.distantships.DistantShips;
import io.github.casjur.distantships.model.ModelHash;
import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.LongSupplier;
import javax.annotation.Nullable;
import net.minecraft.Util;
import net.minecraft.util.thread.ProcessorMailbox;

/**
 * Keeps models on disk, so they do not have to be downloaded again. There is a file for each model, named after its
 * hash, so sub-levels that look the same share one.
 *
 * <p>Everything happens on another thread, in the order of the calls. If the disk does not work, models are simply
 * downloaded.
 */
final class ModelCache {
    /** Files take up at least this much space on most disks. */
    private static final long DISK_BLOCK = 4096;
    /** After removing old models, this part of the maximum size is left. */
    private static final double SIZE_AFTER_CLEANING = 0.8;

    private final Path folder;
    private final LongSupplier maxBytes;
    private final ProcessorMailbox<Runnable> thread = ProcessorMailbox.create(Util.ioPool(), "distantships-cache");

    /** @param maxBytes can change at any time. With 0, nothing is saved. */
    ModelCache(Path folder, LongSupplier maxBytes) {
        this.folder = folder;
        this.maxBytes = maxBytes;
    }

    /** Gives the model, or null if it is not there. */
    CompletableFuture<byte[]> read(ModelHash hash) {
        return CompletableFuture.supplyAsync(() -> readNow(hash), thread::tell);
    }

    @Nullable
    private byte[] readNow(ModelHash hash) {
        Path path = path(hash);
        try {
            byte[] model = Files.readAllBytes(path);
            if (!ModelHash.of(model).equals(hash)) {
                DistantShips.LOGGER.warn("Ignoring {}, because it is damaged", path);
                Files.delete(path);
                return null;
            }
            // Models that were not used for the longest time are removed first.
            Files.setLastModifiedTime(path, FileTime.fromMillis(System.currentTimeMillis()));
            return model;
        } catch (NoSuchFileException e) {
            return null;
        } catch (IOException e) {
            DistantShips.LOGGER.warn("Could not read {}", path, e);
            return null;
        }
    }

    CompletableFuture<Void> write(ModelHash hash, byte[] model) {
        return CompletableFuture.runAsync(() -> writeNow(hash, model), thread::tell);
    }

    private void writeNow(ModelHash hash, byte[] model) {
        if (maxBytes.getAsLong() == 0) {
            return;
        }
        Path path = path(hash);
        try {
            if (!Files.exists(path)) {
                Files.createDirectories(path.getParent());
                // Another game that uses the same folder must not see half a file.
                Path temporary = Files.createTempFile(path.getParent(), null, null);
                Files.write(temporary, model);
                Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            DistantShips.LOGGER.warn("Could not write {}", path, e);
        }
    }

    /** Removes the models that were not used for the longest time, if there are too many. */
    CompletableFuture<Void> clean() {
        return CompletableFuture.runAsync(this::cleanNow, thread::tell);
    }

    private void cleanNow() {
        List<CachedFile> files = new ArrayList<>();
        try {
            if (!Files.exists(folder)) {
                return;
            }
            Files.walkFileTree(folder, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path path, BasicFileAttributes attributes) {
                    files.add(new CachedFile(path, Math.ceilDiv(attributes.size(), DISK_BLOCK) * DISK_BLOCK,
                            attributes.lastModifiedTime()));
                    return FileVisitResult.CONTINUE;
                }
            });
            long total = files.stream().mapToLong(CachedFile::bytes).sum();
            long max = maxBytes.getAsLong();
            if (total <= max) {
                return;
            }
            files.sort(Comparator.comparing(CachedFile::lastUsed));
            for (CachedFile file : files) {
                if (total <= max * SIZE_AFTER_CLEANING) {
                    break;
                }
                Files.deleteIfExists(file.path());
                total -= file.bytes();
            }
        } catch (IOException e) {
            DistantShips.LOGGER.warn("Could not remove old models from {}", folder, e);
        }
    }

    /** Folders with many thousands of files are slow on some systems, so the files are spread over 256 of them. */
    private Path path(ModelHash hash) {
        String name = hash.toString();
        return folder.resolve(name.substring(0, 2)).resolve(name);
    }

    private record CachedFile(Path path, long bytes, FileTime lastUsed) {}
}
