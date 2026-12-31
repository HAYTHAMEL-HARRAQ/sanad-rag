package dev.sanad.embed;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import dev.sanad.TestSettings;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class EmbeddingCacheTest {

    @TempDir
    Path directory;

    @Test
    void findsVectorsAgainAfterARestart() throws IOException {
        cache().put("model", "text", new float[] {0.6f, 0.8f});

        assertThat(cache().get("model", "text")).containsExactly(new float[] {0.6f, 0.8f}, within(0.001f));
        assertThat(cache().get("another model", "text")).isNull();
    }

    @Test
    void survivesAFileCutInTheMiddle() throws IOException {
        cache().put("model", "first", new float[] {1, 0});
        cache().put("model", "second", new float[] {0, 1});
        Path file = directory.resolve("embeddings.bin");
        byte[] bytes = Files.readAllBytes(file);
        Files.write(file, java.util.Arrays.copyOf(bytes, bytes.length - 1));

        assertThat(cache().get("model", "first")).isNotNull();
        assertThat(cache().get("model", "second")).isNull();
    }

    private EmbeddingCache cache() throws IOException {
        return new EmbeddingCache(TestSettings.in(directory));
    }
}
