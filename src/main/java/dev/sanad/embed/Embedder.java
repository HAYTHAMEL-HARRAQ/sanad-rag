package dev.sanad.embed;

import dev.sanad.config.SanadProperties;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Turns questions and passages into vectors of length 1, reusing the ones already in the cache. */
@Component
public class Embedder {

    private static final Logger log = LoggerFactory.getLogger(Embedder.class);

    private final EmbeddingModel model;
    private final EmbeddingCache cache;
    private final String modelName;
    private final SanadProperties.Embedding settings;

    public Embedder(EmbeddingModel model, EmbeddingCache cache, SanadProperties properties,
                    @Value("${spring.ai.openai.embedding.options.model}") String modelName) {
        this.model = model;
        this.cache = cache;
        this.modelName = modelName;
        this.settings = properties.embedding();
    }

    public float[] embedQuestion(String question) {
        return embed(List.of(settings.queryPrefix() + question)).getFirst();
    }

    /** The document title goes in front: a passage alone often doesn't say what it is about. */
    public List<float[]> embedPassages(String title, List<String> passages) {
        return embed(passages.stream().map(text -> settings.passagePrefix() + title + "\n" + text).toList());
    }

    private List<float[]> embed(List<String> texts) {
        List<String> missing = texts.stream().filter(text -> cache.get(modelName, text) == null).distinct().toList();
        for (int i = 0; i < missing.size(); i += settings.batchSize()) {
            List<String> batch = missing.subList(i, Math.min(i + settings.batchSize(), missing.size()));
            List<float[]> vectors = model.embed(batch);
            for (int j = 0; j < batch.size(); j++) {
                cache.put(modelName, batch.get(j), normalize(vectors.get(j)));
            }
            if (missing.size() > settings.batchSize()) {
                log.info("Embedded {} of {} passages", i + batch.size(), missing.size());
            }
        }
        List<float[]> result = new ArrayList<>();
        texts.forEach(text -> result.add(cache.get(modelName, text)));
        return result;
    }

    static float[] normalize(float[] vector) {
        double sum = 0;
        for (float v : vector) {
            sum += v * v;
        }
        float norm = (float) Math.sqrt(sum);
        if (norm == 0) {
            throw new IllegalStateException("The embedding model returned an empty vector");
        }
        float[] unit = new float[vector.length];
        for (int i = 0; i < vector.length; i++) {
            unit[i] = vector[i] / norm;
        }
        return unit;
    }
}
