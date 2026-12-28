package io.github.casjur.distantships.client;

import net.neoforged.neoforge.common.ModConfigSpec;

/** Settings for players, in {@code config/distantships-client.toml} and in the list of mods. */
final class ClientConfig {
    private static final ModConfigSpec.Builder BUILDER = new ModConfigSpec.Builder();

    static final ModConfigSpec.BooleanValue SHOW = BUILDER
            .comment("Show sub-levels that are far away.")
            .define("show", true);
    static final ModConfigSpec.IntValue MAX_DISTANCE = BUILDER
            .comment("Hide everything further away than this, in blocks. The server also has a limit.")
            .defineInRange("max_distance", 100_000, 0, 100_000);
    static final ModConfigSpec.IntValue MIN_PIXELS = BUILDER
            .comment("Hide sub-levels that look smaller than this, in pixels.",
                    "0 shows everything that the server sends.")
            .defineInRange("min_pixels", 0, 0, 100);
    static final ModConfigSpec.IntValue MIN_TEXTURED_PIXELS = BUILDER
            .comment("How many pixels wide a block has to look to get a texture instead of a single colour.",
                    "With a higher value, textures appear when you are closer, and they take less memory.")
            .defineInRange("min_textured_pixels", 3, 1, 100);
    static final ModConfigSpec.BooleanValue TURNING_PARTS = BUILDER
            .comment("Let parts that keep turning turn, such as propellers.")
            .define("turning_parts", true);
    static final ModConfigSpec.IntValue CACHE_MEGABYTES = BUILDER
            .comment("How much space saved models may take up on the disk, in MB. They are not downloaded again.",
                    "This is checked when you join a server. 0 saves no models.")
            .defineInRange("cache_megabytes", 100, 0, 10_000);

    static final ModConfigSpec SPEC = BUILDER.build();

    private ClientConfig() {}
}
