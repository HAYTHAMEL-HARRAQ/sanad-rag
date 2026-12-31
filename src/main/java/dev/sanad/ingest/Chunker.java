package dev.sanad.ingest;

import dev.sanad.config.SanadProperties;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Cuts pages into passages of about the target size. A cut goes between two paragraphs when there is a gap in the second
 * half of the passage. Otherwise it goes between two lines, and the next passage repeats the last lines of this one.
 */
@Component
public class Chunker {

    /** A step between two lines this much larger than usual on the page separates two paragraphs. */
    private static final double PARAGRAPH_GAP = 1.3;

    private final int target;
    private final int overlap;

    @Autowired
    public Chunker(SanadProperties properties) {
        this(properties.chunking().target(), properties.chunking().overlap());
    }

    public Chunker(int target, int overlap) {
        this.target = target;
        this.overlap = overlap;
    }

    public List<Chunk> split(List<PageText> pages) {
        Map<String, Integer> pagesWithLine = countPagesPerLine(pages);
        List<Chunk> chunks = new ArrayList<>();
        for (PageText page : pages) {
            List<Line> body = page.lines().stream()
                    .filter(line -> !isRunningHeader(line, pages.size(), pagesWithLine))
                    .toList();
            splitPage(page.number(), body, chunks);
        }
        return chunks;
    }

    private void splitPage(int page, List<Line> lines, List<Chunk> chunks) {
        double usualStep = usualStep(lines);
        int start = 0;
        while (start < lines.size()) {
            int end = start;
            int size = 0;
            boolean paragraphEnd = false;
            while (end < lines.size() && size < target && !paragraphEnd) {
                size += lines.get(end).text().length() + 1;
                end++;
                paragraphEnd = size >= target / 2 && end < lines.size()
                        && step(lines, end) > PARAGRAPH_GAP * usualStep;
            }
            // A short tail joins this passage instead of becoming a fragment of its own.
            if (length(lines.subList(end, lines.size())) < target / 3) {
                end = lines.size();
            }
            add(page, lines.subList(start, end), chunks);
            if (end == lines.size()) {
                return;
            }
            start = paragraphEnd ? end : Math.max(start + 1, stepBack(lines, end));
        }
    }

    /** Distance from the line before to this one. A new column starts higher, which also separates two texts. */
    private static double step(List<Line> lines, int index) {
        double step = lines.get(index).box().y() - lines.get(index - 1).box().y();
        return step < 0 ? Double.MAX_VALUE : step;
    }

    private static double usualStep(List<Line> lines) {
        double[] steps = IntStream.range(1, lines.size()).mapToDouble(i -> step(lines, i))
                .filter(step -> step > 1).sorted().toArray();
        return steps.length == 0 ? Double.MAX_VALUE : steps[steps.length / 2];
    }

    private int stepBack(List<Line> lines, int end) {
        int start = end;
        int size = 0;
        while (start > 0 && size + lines.get(start - 1).text().length() <= overlap) {
            start--;
            size += lines.get(start).text().length() + 1;
        }
        return start;
    }

    private static void add(int page, List<Line> lines, List<Chunk> chunks) {
        String text = lines.stream().map(Line::text).collect(Collectors.joining("\n"));
        // A few characters alone (a page number, a cover word) can't answer anything.
        if (text.codePoints().filter(Character::isLetter).count() < 20) {
            return;
        }
        chunks.add(new Chunk(page, chunks.size(), text, lines.stream().map(Line::box).toList()));
    }

    private static int length(List<Line> lines) {
        return lines.stream().mapToInt(line -> line.text().length() + 1).sum();
    }

    private static Map<String, Integer> countPagesPerLine(List<PageText> pages) {
        Map<String, Integer> counts = new HashMap<>();
        for (PageText page : pages) {
            page.lines().stream().map(Chunker::withoutDigits).distinct()
                    .forEach(key -> counts.merge(key, 1, Integer::sum));
        }
        return counts;
    }

    /** The same line (page number aside) on more than half of the pages is a header or a footer. */
    private static boolean isRunningHeader(Line line, int pageCount, Map<String, Integer> pagesWithLine) {
        return pageCount >= 6 && pagesWithLine.get(withoutDigits(line)) > pageCount / 2;
    }

    private static String withoutDigits(Line line) {
        return line.text().replaceAll("\\d+", "#");
    }
}
