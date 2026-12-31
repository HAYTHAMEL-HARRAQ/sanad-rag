package dev.sanad.search;

public enum SearchMode {
    /** BM25 with French, English and Arabic stemming: the baseline. */
    KEYWORD,
    /** Nearest embeddings. */
    SEMANTIC,
    /** Both lists merged by rank. */
    HYBRID
}
