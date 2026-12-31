package dev.sanad.ingest;

import java.io.IOException;
import java.io.StringWriter;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.springframework.stereotype.Component;

/**
 * Reads the text of a PDF page by page.
 *
 * <p>Pages in French and English use PDFBox's own order, which follows columns well. Pages that are mostly
 * Arabic are rebuilt from the glyph positions, because PDFBox reorders word by word and mixes up
 * justified lines (see docs/evaluation.md).
 */
@Component
public class PdfReader {

    /** A gap wider than this share of the font size separates two words. */
    private static final float WORD_GAP = 0.3f;

    public List<PageText> read(Path pdf) throws IOException {
        try (PDDocument document = Loader.loadPDF(pdf.toFile())) {
            List<PageText> pages = new ArrayList<>();
            for (int page = 1; page <= document.getNumberOfPages(); page++) {
                Collector collector = new Collector();
                collector.setStartPage(page);
                collector.setEndPage(page);
                collector.writeText(document, new StringWriter());
                List<Line> lines = collector.isMostlyArabic()
                        ? rebuildRightToLeft(collector.glyphs)
                        : collector.lines;
                pages.add(new PageText(page, lines));
            }
            return pages;
        }
    }

    private static List<Line> rebuildRightToLeft(List<TextPosition> glyphs) {
        // Vowel marks sit on their own baseline and search ignores them.
        List<TextPosition> sorted = new ArrayList<>(
                glyphs.stream().filter(g -> !ArabicRepair.isOnlyMarks(g.getUnicode())).toList());
        sorted.sort(Comparator.comparingDouble(TextPosition::getYDirAdj));
        List<List<TextPosition>> rows = new ArrayList<>();
        for (TextPosition glyph : sorted) {
            List<TextPosition> row = rows.isEmpty() ? null : rows.getLast();
            float tolerance = Math.max(2f, glyph.getFontSizeInPt() * 0.35f);
            if (row == null || glyph.getYDirAdj() - row.getFirst().getYDirAdj() > tolerance) {
                row = new ArrayList<>();
                rows.add(row);
            }
            row.add(glyph);
        }
        List<Line> lines = new ArrayList<>();
        for (List<TextPosition> row : rows) {
            // By right edge: the tail of a ra or a waw passes under the next letter, so left edges can swap.
            row.sort(Comparator.comparingDouble(g -> g.getXDirAdj() + g.getWidthDirAdj()));
            List<String> visual = new ArrayList<>();
            float rightEdge = Float.NaN;
            TextPosition previous = null;
            for (TextPosition glyph : row) {
                if (isSecondStrike(previous, glyph)) {
                    continue;
                }
                previous = glyph;
                if (glyph.getXDirAdj() - rightEdge > glyph.getFontSizeInPt() * WORD_GAP) {
                    visual.add(" ");
                }
                visual.add(glyph.getUnicode());
                float right = glyph.getXDirAdj() + glyph.getWidthDirAdj();
                rightEdge = Float.isNaN(rightEdge) ? right : Math.max(rightEdge, right);
            }
            String text = clean(ArabicRepair.repair(RtlLine.toReadingOrder(visual)));
            if (!text.isEmpty()) {
                lines.add(new Line(text, boxOf(row)));
            }
        }
        return lines;
    }

    /** Some PDFs draw a letter twice, a hair apart, to make it bold. */
    private static boolean isSecondStrike(TextPosition previous, TextPosition glyph) {
        return previous != null && previous.getUnicode().equals(glyph.getUnicode())
                && Math.abs(previous.getXDirAdj() - glyph.getXDirAdj()) < glyph.getFontSizeInPt() * 0.1f;
    }

    private static String clean(String text) {
        return text.replace('\u00A0', ' ').replaceAll("\\p{Cntrl}", " ").replaceAll("\\s+", " ").strip();
    }

    private static Box boxOf(List<TextPosition> glyphs) {
        Box box = null;
        for (TextPosition g : glyphs) {
            float height = Math.max(g.getHeightDir(), g.getFontSizeInPt() * 0.7f);
            Box glyphBox = new Box(g.getXDirAdj(), g.getYDirAdj() - height, g.getWidthDirAdj(), height * 1.25f);
            box = box == null ? glyphBox : box.union(glyphBox);
        }
        return box;
    }

    /** Collects PDFBox's lines and, for right-to-left pages, the raw glyphs. */
    private static final class Collector extends PDFTextStripper {
        private final List<TextPosition> glyphs = new ArrayList<>();
        private final List<Line> lines = new ArrayList<>();
        private final StringBuilder text = new StringBuilder();
        private final List<TextPosition> current = new ArrayList<>();

        @Override
        protected void processTextPosition(TextPosition position) {
            if (position.getUnicode() != null && !position.getUnicode().isEmpty()) {
                glyphs.add(position);
            }
            super.processTextPosition(position);
        }

        @Override
        protected void writeString(String word, List<TextPosition> positions) {
            text.append(word);
            current.addAll(positions);
        }

        @Override
        protected void writeWordSeparator() {
            text.append(' ');
        }

        @Override
        protected void writeLineSeparator() {
            flush();
        }

        @Override
        protected void writePageEnd() {
            flush();
        }

        private void flush() {
            String line = clean(text.toString());
            if (!line.isEmpty() && !current.isEmpty()) {
                lines.add(new Line(line, boxOf(current)));
            }
            text.setLength(0);
            current.clear();
        }

        private boolean isMostlyArabic() {
            long arabic = glyphs.stream().filter(g -> RtlLine.isRtl(g.getUnicode())).count();
            long letters = glyphs.stream().filter(g -> Character.isLetter(g.getUnicode().codePointAt(0))).count();
            return arabic * 3 > letters;
        }
    }
}
