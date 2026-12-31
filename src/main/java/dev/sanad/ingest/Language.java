package dev.sanad.ingest;

import java.util.Locale;
import java.util.Set;

/** The three supported languages, with a small detector that works on a single short question. */
public enum Language {
    FR, EN, AR;

    private static final Set<String> FRENCH = Set.of(
            "le", "la", "les", "un", "une", "des", "du", "de", "et", "est", "sont", "dans", "pour", "par", "sur", "que",
            "qui", "quoi", "quel", "quelle", "quels", "quelles", "comment", "combien", "pourquoi", "où", "quand", "ce",
            "cette", "ces", "au", "aux", "avec", "sans", "peut", "doit", "faut", "il", "elle", "on", "nous", "vous", "se",
            "ne", "pas", "plus", "son", "sa", "ses", "en", "à", "y", "l", "d", "qu", "n", "s", "c", "j");
    private static final Set<String> ENGLISH = Set.of(
            "the", "a", "an", "of", "and", "is", "are", "in", "for", "by", "on", "that", "which", "who", "what", "how",
            "many", "much", "why", "where", "when", "this", "these", "at", "with", "without", "can", "must", "should",
            "does", "do", "did", "it", "we", "you", "i", "my", "not", "to", "be", "if", "from", "or", "as", "have", "has");

    public String code() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static Language detect(String text) {
        long arabic = text.codePoints().filter(Language::isArabic).count();
        long latin = text.codePoints().filter(c -> Character.UnicodeScript.of(c) == Character.UnicodeScript.LATIN).count();
        // Arabic technical text mixes in many Latin terms, so a fifth of the letters is enough.
        if (arabic * 4 > latin) {
            return AR;
        }
        int french = 0;
        int english = 0;
        for (String word : text.toLowerCase(Locale.ROOT).split("[^\\p{L}]+")) {
            if (FRENCH.contains(word)) {
                french++;
            }
            if (ENGLISH.contains(word)) {
                english++;
            }
        }
        if (french == english) {
            return text.matches("(?s).*[éèêàùçœîôû].*") ? FR : EN;
        }
        return french > english ? FR : EN;
    }

    static boolean isArabic(int codePoint) {
        return Character.UnicodeScript.of(codePoint) == Character.UnicodeScript.ARABIC;
    }
}
