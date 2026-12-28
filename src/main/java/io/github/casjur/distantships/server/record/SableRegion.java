package io.github.casjur.distantships.server.record;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import javax.annotation.Nullable;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;

/**
 * The files in which Sable saves the sub-levels in an area of 32 x 32 chunks. They are read into memory at once,
 * because Sable can write to them later.
 *
 * <p>There is a file that says for each chunk which sub-levels are in it. Those are in other files, which can also have
 * old sub-levels that are not in any chunk. All these files start with the place and size of 1024 entries.
 *
 * @param chunks    the file with the chunks
 * @param subLevels the files with the sub-levels, by number
 * @param large     the entries that did not fit in those files, by name
 */
record SableRegion(byte[] chunks, Map<Integer, byte[]> subLevels, Map<String, byte[]> large) {
    private static final String CHUNKS_EXTENSION = ".slvlr";
    private static final String SUB_LEVELS_EXTENSION = ".slvls";
    private static final String LARGE_FOLDER_EXTENSION = ".r";
    private static final String LARGE_EXTENSION = ".slvl";

    static final int ENTRIES = 1024;
    private static final int CHUNK_SECTOR_BYTES = 128;
    private static final int SUB_LEVEL_SECTOR_BYTES = 4096;
    /** Says that an entry is in a file of its own. */
    private static final int LARGE_FLAG = 16;

    static List<SableRegion> readAll(Path folder) throws IOException {
        List<SableRegion> regions = new ArrayList<>();
        for (Path chunks : list(folder, CHUNKS_EXTENSION)) {
            String name = withoutExtension(chunks, CHUNKS_EXTENSION);
            Map<Integer, byte[]> subLevels = new HashMap<>();
            for (int i = 0; Files.exists(folder.resolve(name + "." + i + SUB_LEVELS_EXTENSION)); i++) {
                subLevels.put(i, Files.readAllBytes(folder.resolve(name + "." + i + SUB_LEVELS_EXTENSION)));
            }
            Map<String, byte[]> large = new HashMap<>();
            for (Path path : list(folder.resolve(name + LARGE_FOLDER_EXTENSION), LARGE_EXTENSION)) {
                large.put(withoutExtension(path, LARGE_EXTENSION), Files.readAllBytes(path));
            }
            regions.add(new SableRegion(Files.readAllBytes(chunks), subLevels, large));
        }
        return regions;
    }

    private static List<Path> list(Path folder, String extension) throws IOException {
        if (!Files.isDirectory(folder)) {
            return List.of();
        }
        try (Stream<Path> paths = Files.list(folder)) {
            return paths.filter(path -> path.toString().endsWith(extension)).toList();
        }
    }

    private static String withoutExtension(Path path, String extension) {
        String name = path.getFileName().toString();
        return name.substring(0, name.length() - extension.length());
    }

    long size() {
        return chunks.length + Stream.of(subLevels.values(), large.values())
                .flatMap(Collection::stream).mapToLong(file -> file.length).sum();
    }

    /** Returns where the sub-levels in a chunk are, for {@link #readSubLevel}. */
    int[] readChunk(int index) throws IOException {
        CompoundTag tag = read(chunks, CHUNK_SECTOR_BYTES, index);
        return tag == null ? new int[0] : tag.getIntArray("pointers");
    }

    /** Returns null if there is nothing at that place. */
    @Nullable
    CompoundTag readSubLevel(int pointer) throws IOException {
        byte[] file = subLevels.get(pointer >> 16);
        return file == null ? null : read(file, SUB_LEVEL_SECTOR_BYTES, pointer & 0xFFFF);
    }

    @Nullable
    private CompoundTag read(byte[] file, int sectorBytes, int index) throws IOException {
        if (index >= ENTRIES || file.length < ENTRIES * Integer.BYTES) {
            return null;
        }
        // The first sector is in the upper 24 bits, and the number of sectors in the others.
        int start = (ByteBuffer.wrap(file).getInt(index * Integer.BYTES) >>> 8) * sectorBytes;
        if (start == 0) {
            return null;
        }
        if (start < 0 || start + Integer.BYTES >= file.length) {
            throw new IOException("Entry " + index + " starts outside the file");
        }
        ByteBuffer entry = ByteBuffer.wrap(file, start, file.length - start);
        int length = entry.getInt() - 1;
        boolean isLarge = (entry.get() & LARGE_FLAG) != 0;
        byte[] data;
        if (isLarge) {
            data = large.get(String.valueOf(index));
        } else {
            data = length < 0 || length > entry.remaining()
                    ? null : Arrays.copyOfRange(file, entry.position(), entry.position() + length);
        }
        if (data == null) {
            throw new IOException("Entry " + index + " is not complete");
        }
        return NbtIo.readCompressed(new ByteArrayInputStream(data), NbtAccounter.unlimitedHeap());
    }
}
