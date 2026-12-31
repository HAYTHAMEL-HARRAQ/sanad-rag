package dev.sanad.config;

import dev.sanad.search.SearchMode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.nio.file.Path;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/** Everything under {@code sanad.*} in application.yml. */
@Validated
@ConfigurationProperties("sanad")
public record SanadProperties(
        /* PDFs indexed at start-up, with an optional sources.json next to them. */
        @NotNull Path corpusDir,
        /* Index and uploaded files. Can be deleted at any time: it is rebuilt at start-up. */
        @NotNull Path dataDir,
        /* Embeddings computed earlier, so the sample corpus starts without waiting for the model. */
        @NotNull Path embeddingCache,
        @DefaultValue("true") boolean uploadsEnabled,
        @Valid @DefaultValue Chunking chunking,
        @Valid @DefaultValue Embedding embedding,
        @Valid @DefaultValue Retrieval retrieval) {

    /** Sizes in characters. */
    public record Chunking(@Min(200) @DefaultValue("600") int target, @Min(0) @DefaultValue("150") int overlap) {
    }

    /** Text put in front of a question or a passage before it is embedded. Depends on the model. */
    public record Embedding(@DefaultValue("") String queryPrefix, @DefaultValue("") String passagePrefix,
                            @Min(1) @DefaultValue("16") int batchSize) {
    }

    /** @param minSimilarity under this cosine similarity, the assistant refuses without calling the LLM */
    public record Retrieval(@DefaultValue("SEMANTIC") SearchMode mode, @Min(1) @Max(20) @DefaultValue("6") int topK,
                            @DefaultValue("0.0") double minSimilarity) {
    }
}
