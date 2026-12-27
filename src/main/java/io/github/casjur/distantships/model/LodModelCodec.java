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
import net.minecraft.world.level.block.state.BlockState;

/**
 * Turns a {@link LodModel} into compressed bytes and back. Safe to use on any thread.
 *
 * <p>Blocks are stored by name, so the bytes stay valid when mods are added or removed. Equal models give equal
 * bytes.
 */
public final class LodModelCodec {
    /** Far more than a real model needs, and less than Minecraft allows in one message. */
    public static final int MAX_BYTES = 512 * 1024;

    /** Far more than a real model needs. Protects against damaged data that unpacks to something huge. */
    private static final long MAX_UNPACKED_BYTES = 16 * 1024 * 1024;

    private LodModelCodec() {}

    public static byte[] encode(LodModel model) {
        ListTag palette = new ListTag();
        model.palette().forEach(state -> palette.add(NbtUtils.writeBlockState(state)));
        ByteBuffer cells = ByteBuffer.allocate(model.cells().length * Short.BYTES);
        cells.asShortBuffer().put(model.cells());

        CompoundTag tag = new CompoundTag();
        tag.putLong("origin", model.origin().asLong());
        tag.putInt("cell_size", model.cellSize());
        tag.putIntArray("size", new int[] {model.sizeX(), model.sizeY(), model.sizeZ()});
        tag.put("palette", palette);
        tag.putByteArray("cells", cells.array());

        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try {
            NbtIo.writeCompressed(tag, bytes);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        if (bytes.size() > MAX_BYTES) {
            throw new IllegalStateException("The model is too large: " + bytes.size() + " bytes");
        }
        return bytes.toByteArray();
    }

    /** @throws IOException if the bytes are not a valid model */
    public static LodModel decode(byte[] bytes, HolderGetter<Block> blocks) throws IOException {
        CompoundTag tag = NbtIo.readCompressed(
                new ByteArrayInputStream(bytes), NbtAccounter.create(MAX_UNPACKED_BYTES));
        List<BlockState> palette = new ArrayList<>();
        for (Tag state : tag.getList("palette", Tag.TAG_COMPOUND)) {
            palette.add(NbtUtils.readBlockState(blocks, (CompoundTag) state));
        }
        byte[] cellBytes = tag.getByteArray("cells");
        short[] cells = new short[cellBytes.length / Short.BYTES];
        ByteBuffer.wrap(cellBytes).asShortBuffer().get(cells);

        int[] size = tag.getIntArray("size");
        if (size.length != 3 || (long) size[0] * size[1] * size[2] != cells.length) {
            throw new IOException("The size of the model does not match its cells");
        }
        for (short cell : cells) {
            if (cell < 0 || cell > palette.size()) {
                throw new IOException("The model has a cell without a block");
            }
        }
        return new LodModel(BlockPos.of(tag.getLong("origin")), tag.getInt("cell_size"), size[0], size[1], size[2],
                List.copyOf(palette), cells);
    }
}
