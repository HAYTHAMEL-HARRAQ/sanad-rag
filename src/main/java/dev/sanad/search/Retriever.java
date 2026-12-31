package dev.sanad.search;

import dev.sanad.embed.Embedder;
import java.util.List;
import org.springframework.stereotype.Service;

@Service
public class Retriever {

    /**
     * @param passages best first
     * @param similarity highest cosine similarity between the question and any passage, whatever the mode;
     *                   NaN in keyword mode, where the question isn't embedded
     */
    public record Result(List<Passage> passages, double similarity) {
    }

    private final PassageIndex index;
    private final Embedder embedder;

    public Retriever(PassageIndex index, Embedder embedder) {
        this.index = index;
        this.embedder = embedder;
    }

    public Result retrieve(String question, SearchMode mode, int limit) {
        if (mode == SearchMode.KEYWORD) {
            return new Result(index.searchKeywords(question, limit), Double.NaN);
        }
        float[] vector = embedder.embedQuestion(question);
        List<Passage> nearest = index.searchVectors(vector, limit);
        double similarity = nearest.isEmpty() ? 0 : nearest.getFirst().score();
        return new Result(mode == SearchMode.SEMANTIC ? nearest : index.searchBoth(question, vector, limit), similarity);
    }
}
