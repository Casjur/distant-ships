package io.github.casjur.distantships.server.record;

import io.github.casjur.distantships.model.BlockSnapshot;
import io.github.casjur.distantships.model.LodAssembly;
import io.github.casjur.distantships.model.LodModelBuilder;
import io.github.casjur.distantships.model.LodModelCodec;
import io.github.casjur.distantships.model.ModelHash;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import javax.annotation.Nullable;
import org.joml.Vector3dc;

/** Makes the models of sub-levels, in the way that they are stored and sent. */
final class ModelMaker {
    /**
     * Where models are made. Minecraft makes and loads chunks on its own background threads, which players wait for, so
     * do not keep those busy.
     */
    static final Executor THREAD = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "Distant Ships models");
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY);
        return thread;
    });

    private ModelMaker() {}

    /**
     * Returns null if the blocks have not changed.
     *
     * @param lastFingerprint of the last model, or 0 to always make a new one
     */
    @Nullable
    static Result makeIfChanged(BlockSnapshot body, List<BlockSnapshot> parts, long lastFingerprint) {
        long fingerprint = body.fingerprint();
        for (BlockSnapshot part : parts) {
            fingerprint = fingerprint * 31 + part.fingerprint();
        }
        return fingerprint == lastFingerprint ? null : make(body, parts, fingerprint);
    }

    static Result make(BlockSnapshot body, List<BlockSnapshot> parts, long fingerprint) {
        LodAssembly model = new LodAssembly(
                LodModelBuilder.build(body), parts.stream().map(LodModelBuilder::build).toList());
        byte[] bytes = LodModelCodec.encode(model);
        while (bytes.length > LodModelCodec.MAX_BYTES) {
            model = model.coarser();
            bytes = LodModelCodec.encode(model);
        }
        return new Result(fingerprint, bytes, ModelHash.of(bytes), model.body().center(), model.body().radius());
    }

    /**
     * A finished model.
     *
     * @param fingerprint identifies the blocks that it was made from, or 0 if that is not known
     * @param center      the middle of the body, in the coordinates of Sable's plot
     * @param radius      the distance from there to the corners, in blocks
     */
    record Result(long fingerprint, byte[] model, ModelHash hash, Vector3dc center, double radius) {}
}
