package io.github.casjur.distantships.server;

import net.neoforged.neoforge.common.ModConfigSpec;

/** Settings for server owners, in {@code serverconfig/distantships-server.toml} in the world folder. */
public final class ServerConfig {
    private static final ModConfigSpec.Builder BUILDER = new ModConfigSpec.Builder();

    static final ModConfigSpec.IntValue MAX_DISTANCE = BUILDER
            .comment("How far away players can see sub-levels, in blocks. 0 turns the mod off.")
            .defineInRange("max_distance", 5000, 0, 100_000);
    static final ModConfigSpec.IntValue MODEL_KILOBYTES_PER_SECOND = BUILDER
            .comment("How fast models are sent to each player, for example after joining. Each model is sent once.")
            .defineInRange("model_kilobytes_per_second", 64, 1, 10_000);

    public static final ModConfigSpec SPEC = BUILDER.build();

    private ServerConfig() {}
}
