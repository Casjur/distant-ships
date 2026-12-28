package io.github.casjur.distantships.model;

import io.netty.buffer.ByteBuf;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import net.minecraft.network.codec.StreamCodec;

/** Identifies a model by its bytes: the first half of their SHA-256. */
public record ModelHash(long high, long low) {
    public static final StreamCodec<ByteBuf, ModelHash> STREAM_CODEC = StreamCodec.of(
            (buffer, hash) -> buffer.writeLong(hash.high).writeLong(hash.low),
            buffer -> new ModelHash(buffer.readLong(), buffer.readLong()));

    /** @param model encoded by {@link LodModelCodec} */
    public static ModelHash of(byte[] model) {
        try {
            ByteBuffer digest = ByteBuffer.wrap(MessageDigest.getInstance("SHA-256").digest(model));
            return new ModelHash(digest.getLong(), digest.getLong());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Every Java version has SHA-256", e);
        }
    }

    /** Returns 32 characters that can be used as the name of a file. */
    @Override
    public String toString() {
        HexFormat hex = HexFormat.of();
        return hex.toHexDigits(high) + hex.toHexDigits(low);
    }
}
