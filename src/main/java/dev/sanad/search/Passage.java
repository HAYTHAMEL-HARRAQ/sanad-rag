package dev.sanad.search;

import dev.sanad.ingest.Box;
import java.util.List;

/** A passage found by a search. */
public record Passage(String documentId, int page, int position, String text, List<Box> boxes, double score) {

    String key() {
        return documentId + "#" + position;
    }

    Passage withScore(double newScore) {
        return new Passage(documentId, page, position, text, boxes, newScore);
    }
}
