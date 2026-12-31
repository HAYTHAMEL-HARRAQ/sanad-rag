package dev.sanad.ingest;

import java.util.List;
import java.util.stream.Collectors;

/** Text of one page. {@code number} starts at 1, like in a PDF viewer. */
public record PageText(int number, List<Line> lines) {

    public String text() {
        return lines.stream().map(Line::text).collect(Collectors.joining("\n"));
    }
}
