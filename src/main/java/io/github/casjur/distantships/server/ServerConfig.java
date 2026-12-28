package io.github.casjur.distantships.server;

import net.neoforged.neoforge.common.ModConfigSpec;

/** Settings for server owners, in {@code config/distantships-server.toml}. */
public final class ServerConfig {
    private static final ModConfigSpec.Builder BUILDER = new ModConfigSpec.Builder();

    public static final ModConfigSpec.IntValue MAX_DISTANCE = BUILDER
            .comment("How far away players can see sub-levels, in blocks. 0 sends nothing to players.",
                    "Small sub-levels disappear sooner, when they are only about two pixels wide.")
            .defineInRange("max_distance", 5000, 0, 100_000);
    public static final ModConfigSpec.IntValue MIN_SIZE = BUILDER
            .comment("Sub-levels with a longest side of fewer blocks than this are ignored, such as debris.",
                    "For connected sub-levels, the size of the whole group counts.")
            .defineInRange("min_size", 4, 1, 1000);
    public static final ModConfigSpec.IntValue MODEL_KILOBYTES_PER_SECOND = BUILDER
            .comment("How fast models are sent to each player, for example after joining.",
                    "A model is only sent again when its blocks change.")
            .defineInRange("model_kilobytes_per_second", 64, 1, 10_000);
    public static final ModConfigSpec.IntValue TICKS_BETWEEN_UPDATES = BUILDER
            .comment("How often players get new positions, in ticks. With a higher value, this mod takes less time and",
                    "traffic, but distant sub-levels react later when they turn or stop.")
            .worldRestart()
            .defineInRange("ticks_between_updates", 10, 10, 40);
    public static final ModConfigSpec.BooleanValue MOVING_PARTS = BUILDER
            .comment("Include parts that move separately, such as propellers. Without this, they are missing far away.",
                    "After a change, a sub-level keeps its old model until it is loaded again.")
            .define("moving_parts", true);
    public static final ModConfigSpec.BooleanValue READ_EXISTING = BUILDER
            .comment("Read the sub-levels that existed before this mod was installed from the files of Sable.",
                    "This happens once, when the server starts. The files are not changed.",
                    "Without this, players only see such a sub-level from far away after it was loaded once.")
            .define("read_existing_sub_levels", true);

    public static final ModConfigSpec SPEC = BUILDER.build();

    private ServerConfig() {}
}
