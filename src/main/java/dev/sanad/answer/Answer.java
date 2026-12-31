package dev.sanad.answer;

import dev.sanad.ingest.Language;
import dev.sanad.search.Passage;
import java.util.List;

/**
 * @param text       the answer with its [n] marks, or a refusal in the language of the question
 * @param reason     why there is no answer, null when there is one
 * @param similarity how close the best passage is to the question, null in keyword mode
 * @param unverified numbers in the answer that the cited passages don't contain
 */
public record Answer(String question, Language language, boolean answered, String text, Reason reason,
                     List<Source> sources, Double similarity, List<String> unverified, long retrievalMillis,
                     long totalMillis) {

    public enum Reason {
        /** No passage is close enough to the question; the LLM was not called. */
        NOTHING_CLOSE,
        /** The LLM read the passages and did not find the answer in them. */
        NOT_IN_PASSAGES,
        /** The LLM answered without pointing to a passage, so the answer can't be checked. */
        NO_CITATION
    }

    /** @param number the n of the [n] marks */
    public record Source(int number, String title, boolean cited, Passage passage) {
    }
}
