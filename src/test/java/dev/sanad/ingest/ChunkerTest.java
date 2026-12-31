package dev.sanad.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class ChunkerTest {

    private final Chunker chunker = new Chunker(300, 80);

    @Test
    void neverCrossesAPage() {
        List<Chunk> chunks = chunker.split(List.of(page(1, "first", 4), page(2, "second", 4)));

        assertThat(chunks).extracting(Chunk::page).containsExactly(1, 2);
        assertThat(chunks.getFirst().text()).doesNotContain("second");
    }

    @Test
    void cutsLongPagesWithAnOverlapAndLosesNoLine() {
        PageText page = page(1, "line", 30);
        List<Chunk> chunks = chunker.split(List.of(page));

        assertThat(chunks).hasSizeGreaterThan(2);
        for (Line line : page.lines()) {
            assertThat(chunks).anyMatch(chunk -> chunk.text().contains(line.text()));
        }
        String lastLine = chunks.get(0).text().lines().reduce((a, b) -> b).orElseThrow();
        assertThat(chunks.get(1).text()).contains(lastLine);
    }

    @Test
    void cutsAtAParagraphGapWithoutOverlap() {
        List<Line> lines = new ArrayList<>(page(1, "intro", 7).lines());
        page(1, "table", 9).lines().forEach(line ->
                lines.add(new Line(line.text(), new Box(0, line.box().y() + 90, 100, 10))));

        List<Chunk> chunks = chunker.split(List.of(new PageText(1, lines)));

        assertThat(chunks).hasSize(2);
        assertThat(chunks.get(0).text()).doesNotContain("table");
        assertThat(chunks.get(1).text()).doesNotContain("intro").startsWith("table number aa");
    }

    @Test
    void keepsOneBoxPerLine() {
        Chunk chunk = chunker.split(List.of(page(1, "line", 4))).getFirst();

        assertThat(chunk.boxes()).hasSize(4);
        assertThat(chunk.boxes().get(2).y()).isEqualTo(20);
    }

    @Test
    void dropsHeadersRepeatedOnMostPages() {
        List<PageText> pages = new ArrayList<>();
        for (int number = 1; number <= 8; number++) {
            List<Line> lines = new ArrayList<>(page(number, "body of page " + (char) ('a' + number), 3).lines());
            lines.add(new Line("Security standard, page " + number, new Box(0, 0, 10, 10)));
            pages.add(new PageText(number, lines));
        }

        assertThat(chunker.split(pages)).hasSize(8).noneMatch(chunk -> chunk.text().contains("Security standard"));
    }

    private static PageText page(int number, String word, int lines) {
        return new PageText(number, IntStream.range(0, lines)
                .mapToObj(i -> new Line(word + " number " + (char) ('a' + i % 26) + (char) ('a' + i / 26) + " of this page",
                        new Box(0, i * 10, 100, 10)))
                .toList());
    }
}
