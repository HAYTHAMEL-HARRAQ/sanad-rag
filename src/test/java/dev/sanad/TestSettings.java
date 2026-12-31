package dev.sanad;

import dev.sanad.config.SanadProperties;
import dev.sanad.search.SearchMode;
import java.nio.file.Path;

public final class TestSettings {

    private TestSettings() {
    }

    public static SanadProperties in(Path directory) {
        return new SanadProperties(directory.resolve("corpus"), directory, directory.resolve("no-cache.bin"), true,
                new SanadProperties.Chunking(900, 150), new SanadProperties.Embedding("", "", 16),
                new SanadProperties.Retrieval(SearchMode.SEMANTIC, 5, 0));
    }
}
