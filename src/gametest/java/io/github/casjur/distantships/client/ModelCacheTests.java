package io.github.casjur.distantships.client;

import io.github.casjur.distantships.DistantShips;
import io.github.casjur.distantships.model.ModelHash;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.Arrays;
import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.apache.commons.io.FileUtils;

/** Tests the part of the client that also works on a server. */
@GameTestHolder(DistantShips.MODID)
@PrefixGameTestTemplate(false)
public class ModelCacheTests {
    @GameTest(template = "empty")
    public static void cacheKeepsModels(GameTestHelper helper) throws IOException {
        Path folder = Files.createTempDirectory("distantships");
        byte[] model = {1, 2, 3};
        ModelHash hash = ModelHash.of(model);
        ModelCache cache = new ModelCache(folder, () -> 1_000_000);
        helper.assertTrue(cache.read(hash).join() == null, "There is a model before it was written");
        cache.write(hash, model);
        cache.write(hash, model);
        helper.assertTrue(Arrays.equals(cache.read(hash).join(), model), "The model is different");
        helper.assertTrue(Arrays.equals(new ModelCache(folder, () -> 1_000_000).read(hash).join(), model),
                "The model is gone after a restart");

        helper.assertValueEqual(files(folder).size(), 1, "files");
        Files.write(files(folder).getFirst(), new byte[] {1, 2});
        helper.assertTrue(cache.read(hash).join() == null, "A damaged model was used");
        cache.write(hash, model);
        helper.assertTrue(Arrays.equals(cache.read(hash).join(), model), "A damaged model was not replaced");
        FileUtils.deleteDirectory(folder.toFile());
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void cacheRemovesOldestModels(GameTestHelper helper) throws IOException {
        Path folder = Files.createTempDirectory("distantships");
        // Each file counts as 4096 bytes, so there is only space for 10.
        ModelCache cache = new ModelCache(folder, () -> 10 * 4096);
        List<ModelHash> hashes = IntStream.range(0, 12).mapToObj(i -> {
            byte[] model = {(byte) i};
            cache.write(ModelHash.of(model), model).join();
            return ModelHash.of(model);
        }).toList();
        for (Path file : files(folder)) {
            Files.setLastModifiedTime(file, FileTime.fromMillis(0));
        }
        // Reading a model counts as using it.
        cache.read(hashes.getFirst()).join();
        cache.clean().join();
        helper.assertValueEqual(files(folder).size(), 8, "models that are left");
        helper.assertTrue(cache.read(hashes.getFirst()).join() != null, "A model that was just used is gone");
        FileUtils.deleteDirectory(folder.toFile());
        helper.succeed();
    }

    private static List<Path> files(Path folder) throws IOException {
        try (Stream<Path> paths = Files.walk(folder)) {
            return paths.filter(Files::isRegularFile).toList();
        }
    }
}
