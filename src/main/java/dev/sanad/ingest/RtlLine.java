package dev.sanad.ingest;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Puts the glyphs of a right-to-left line back into reading order.
 *
 * <p>A PDF stores where each glyph sits, not the order in which it is read. Sorted by x, an Arabic line
 * comes out backwards, except for the Latin words and the numbers inside it. So the whole line is
 * reversed, then every left-to-right run is reversed back.
 */
final class RtlLine {

    private static final String BRACKETS = "()[]{}";

    private RtlLine() {
    }

    /** @param visual glyphs from left to right; one glyph can hold several letters (a ligature) */
    static String toReadingOrder(List<String> visual) {
        List<String> glyphs = new ArrayList<>(visual);
        Collections.reverse(glyphs);
        int i = 0;
        while (i < glyphs.size()) {
            if (!isLtr(glyphs.get(i))) {
                i++;
                continue;
            }
            int end = i;
            for (int j = i + 1; j < glyphs.size() && !isRtl(glyphs.get(j)); j++) {
                if (isLtr(glyphs.get(j))) {
                    end = j;
                }
            }
            Collections.reverse(glyphs.subList(i, end + 1));
            i = end + 1;
        }
        return mirrorIfNeeded(String.join("", glyphs));
    }

    /**
     * Some PDFs store the bracket that is drawn, others the one that is meant. A bracket opens when it has a
     * space before it and a word after it, so the spaces tell which of the two this line has.
     */
    private static String mirrorIfNeeded(String line) {
        int asMeant = 0;
        int asDrawn = 0;
        for (int i = 0; i < line.length(); i++) {
            int bracket = BRACKETS.indexOf(line.charAt(i));
            if (bracket < 0) {
                continue;
            }
            boolean spaceBefore = i == 0 || Character.isWhitespace(line.charAt(i - 1));
            boolean spaceAfter = i == line.length() - 1 || Character.isWhitespace(line.charAt(i + 1));
            if (spaceBefore != spaceAfter) {
                boolean opens = bracket % 2 == 0;
                if (opens == spaceBefore) {
                    asMeant++;
                } else {
                    asDrawn++;
                }
            }
        }
        if (asDrawn <= asMeant) {
            return line;
        }
        StringBuilder mirrored = new StringBuilder(line);
        for (int i = 0; i < mirrored.length(); i++) {
            int bracket = BRACKETS.indexOf(mirrored.charAt(i));
            if (bracket >= 0) {
                mirrored.setCharAt(i, BRACKETS.charAt(bracket ^ 1));
            }
        }
        return mirrored.toString();
    }

    static boolean isRtl(String glyph) {
        return glyph.codePoints().anyMatch(c -> Language.isArabic(c) && !isArabicDigit(c));
    }

    private static boolean isLtr(String glyph) {
        return glyph.codePoints().anyMatch(c -> Character.isDigit(c)
                || (Character.isLetter(c) && !Language.isArabic(c)));
    }

    private static boolean isArabicDigit(int c) {
        return (c >= 0x0660 && c <= 0x0669) || (c >= 0x06F0 && c <= 0x06F9);
    }
}
