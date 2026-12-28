package io.github.casjur.distantships.model;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderGetter;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.block.Block;

/**
 * Turns a {@link LodAssembly} into compressed bytes and back. Safe to use on any thread.
 *
 * <p>Blocks are stored by name, so the bytes stay valid when mods are added or removed. Equal models give equal
 * bytes.
 */
public final class LodModelCodec {
    /** Models of more bytes than this are not sent. Use {@link LodAssembly#coarser} for those. */
    public static final int MAX_BYTES = 256 * 1024;

    /** Far more than a real model needs. Protects against damaged data that unpacks to something huge. */
    private static final long MAX_UNPACKED_BYTES = 16 * 1024 * 1024;

    private LodModelCodec() {}

    public static byte[] encode(LodAssembly assembly) {
        CompoundTag tag = toTag(assembly.body());
        ListTag parts = new ListTag();
        assembly.parts().forEach(part -> parts.add(toTag(part)));
        tag.put("parts", parts);

        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try {
            NbtIo.writeCompressed(tag, bytes);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }

    private static CompoundTag toTag(LodModel model) {
        ListTag palette = new ListTag();
        for (LodBlock block : model.palette()) {
            CompoundTag blockTag = NbtUtils.writeBlockState(block.state());
            if (block.data() != null) {
                blockTag.put("data", block.data());
            }
            palette.add(blockTag);
        }
        ByteBuffer cells = ByteBuffer.allocate(model.cells().length * Short.BYTES);
        cells.asShortBuffer().put(model.cells());

        CompoundTag tag = new CompoundTag();
        tag.putLong("origin", model.origin().asLong());
        tag.putInt("cell_size", model.cellSize());
        tag.putIntArray("size", new int[] {model.sizeX(), model.sizeY(), model.sizeZ()});
        tag.put("palette", palette);
        tag.putByteArray("cells", cells.array());
        return tag;
    }

    /** @throws IOException if the bytes are not a valid model */
    public static LodAssembly decode(byte[] bytes, HolderGetter<Block> blocks) throws IOException {
        CompoundTag tag = NbtIo.readCompressed(
                new ByteArrayInputStream(bytes), NbtAccounter.create(MAX_UNPACKED_BYTES));
        List<LodModel> parts = new ArrayList<>();
        for (Tag part : tag.getList("parts", Tag.TAG_COMPOUND)) {
            parts.add(fromTag((CompoundTag) part, blocks));
        }
        return new LodAssembly(fromTag(tag, blocks), List.copyOf(parts));
    }

    private static LodModel fromTag(CompoundTag tag, HolderGetter<Block> blocks) throws IOException {
        List<LodBlock> palette = new ArrayList<>();
        for (Tag entry : tag.getList("palette", Tag.TAG_COMPOUND)) {
            CompoundTag blockTag = (CompoundTag) entry;
            palette.add(new LodBlock(NbtUtils.readBlockState(blocks, blockTag),
                    blockTag.contains("data", Tag.TAG_COMPOUND) ? blockTag.getCompound("data") : null));
        }
        byte[] cellBytes = tag.getByteArray("cells");
        short[] cells = new short[cellBytes.length / Short.BYTES];
        ByteBuffer.wrap(cellBytes).asShortBuffer().get(cells);

        int[] size = tag.getIntArray("size");
        if (size.length != 3 || size[0] <= 0 || size[1] <= 0 || size[2] <= 0 || tag.getInt("cell_size") <= 0
                || (long) size[0] * size[1] * size[2] != cells.length) {
            throw new IOException("The size of the model does not match its cells");
        }
        for (short cell : cells) {
            if (cell < LodModel.HIDDEN || cell > palette.size()) {
                throw new IOException("The model has a cell without a block");
            }
        }
        return new LodModel(BlockPos.of(tag.getLong("origin")), tag.getInt("cell_size"), size[0], size[1], size[2],
                List.copyOf(palette), cells);
    }
}
