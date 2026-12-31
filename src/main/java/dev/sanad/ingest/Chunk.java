package dev.sanad.ingest;

import java.util.List;

/** A passage of one page. It never crosses a page, so its citation is always exact. */
public record Chunk(int page, int position, String text, List<Box> boxes) {
}
