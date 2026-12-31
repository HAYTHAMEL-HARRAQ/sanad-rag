package dev.sanad.ingest;

import java.text.Normalizer;
import java.util.regex.Pattern;

/**
 * Repairs Arabic text whose PDF font maps some glyphs to the wrong letter.
 *
 * <p>Each rule relies on spelling: it only touches sequences that cannot be a real Arabic word.
 */
final class ArabicRepair {

    private static final Pattern TATWEEL = Pattern.compile("\u0640+");
    private static final Pattern MARKS = Pattern.compile("[\u064B-\u0652\u0670]+");
    private static final Pattern INVISIBLE = Pattern.compile("[\u200B-\u200F\u202A-\u202E\u2066-\u2069\uFEFF]");
    /** Alef maqsura only exists at the end of a word. Anywhere else, the font meant a jeem. */
    private static final Pattern MAQSURA_INSIDE_WORD = Pattern.compile("\u0649(?=[\u0621-\u064A])");
    /** "ila" and "ala" that lost their last letter, alone or after wa/fa. */
    private static final Pattern CUT_PREPOSITION =
            Pattern.compile("(?<![\u0621-\u0652])([\u0648\u0641]?(?:\u0625\u0644|\u0639\u0644))(?![\u0621-\u0652])");

    private ArabicRepair() {
    }

    static boolean isOnlyMarks(String glyph) {
        return MARKS.matcher(glyph).matches();
    }

    static String repair(String text) {
        // NFKC turns presentation forms such as the lam-alef ligature into plain letters.
        String s = Normalizer.normalize(text, Normalizer.Form.NFKC);
        s = INVISIBLE.matcher(s).replaceAll("");
        s = TATWEEL.matcher(s).replaceAll("");
        s = MARKS.matcher(s).replaceAll("");
        s = MAQSURA_INSIDE_WORD.matcher(s).replaceAll("\u062C");
        return CUT_PREPOSITION.matcher(s).replaceAll("$1\u0649");
    }
}
