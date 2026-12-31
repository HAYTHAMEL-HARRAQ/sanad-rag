package dev.sanad.answer;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads and checks the [n] marks that the LLM puts in its answer. */
final class Citations {

    private static final Pattern MARK = Pattern.compile("\\[\\s*(\\d+(?:\\s*[,،;]\\s*\\d+)*)\\s*]");
    private static final Pattern NUMBER = Pattern.compile("\\d+(?:[.,]\\d+)*");
    private static final Map<String, String> NUMBER_WORDS = Map.ofEntries(
            words("1", "one", "un", "une", "واحد", "واحدة"), words("2", "two", "deux", "اثنين", "اثنان", "يومين", "شهرين", "عامين", "سنتين", "أسبوعين"),
            words("3", "three", "trois", "ثلاثة", "ثلاث"), words("4", "four", "quatre", "أربعة", "أربع"),
            words("5", "five", "cinq", "خمسة", "خمس"), words("6", "six", "ستة", "ست"),
            words("7", "seven", "sept", "سبعة", "سبع"), words("8", "eight", "huit", "ثمانية", "ثماني"),
            words("9", "nine", "neuf", "تسعة", "تسع"), words("10", "ten", "dix", "عشرة", "عشر"),
            words("12", "twelve", "douze"), words("15", "fifteen", "quinze"), words("20", "twenty", "vingt"),
            words("30", "thirty", "trente"));

    private Citations() {
    }

    /** Rewrites every mark as [n], one number each, and drops the ones that point to no passage. A mark alone on its line joins the line before. */
    static String clean(String answer, int passageCount) {
        return MARK.matcher(westernDigits(answer)).replaceAll(match -> {
            StringBuilder marks = new StringBuilder();
            for (String number : match.group(1).split("\\D+")) {
                if (number.length() < 4 && Integer.parseInt(number) >= 1 && Integer.parseInt(number) <= passageCount) {
                    marks.append('[').append(Integer.parseInt(number)).append(']');
                }
            }
            return Matcher.quoteReplacement(marks.toString());
        }).replaceAll("\\s*\\R\\s*(?=(?:\\[\\d+])+\\s*(?:\\R|$))", " ").strip();
    }

    static Set<Integer> numbers(String cleanAnswer) {
        Set<Integer> numbers = new LinkedHashSet<>();
        Matcher matcher = MARK.matcher(cleanAnswer);
        while (matcher.find()) {
            numbers.add(Integer.parseInt(matcher.group(1)));
        }
        return numbers;
    }

    /** Numbers stated in the answer that appear nowhere in the cited passages: a cheap sign of invention. */
    static List<String> unverifiedNumbers(String cleanAnswer, String citedText) {
        Set<String> known = numbersIn(citedText);
        String words = Normalizer.normalize(citedText.toLowerCase(Locale.ROOT), Normalizer.Form.NFKC);
        NUMBER_WORDS.forEach((digits, pattern) -> {
            if (Pattern.compile("(?<!\\p{L})(?:" + pattern + ")(?!\\p{L})").matcher(words).find()) {
                known.add(digits);
            }
        });
        List<String> unverified = new ArrayList<>(numbersIn(MARK.matcher(cleanAnswer).replaceAll(" ")));
        unverified.removeAll(known);
        return unverified;
    }

    private static Set<String> numbersIn(String text) {
        Set<String> numbers = new LinkedHashSet<>();
        Matcher matcher = NUMBER.matcher(westernDigits(text).replaceAll("(?<=\\d)[\\u00A0\\u202F ،](?=\\d{3}(?!\\d))", ""));
        while (matcher.find()) {
            // 10,000 and 10.000 are the same number
            numbers.add(matcher.group().replaceAll("[.,](?=\\d{3}(?!\\d))", "").replace(',', '.'));
        }
        return numbers;
    }

    private static String westernDigits(String text) {
        StringBuilder result = new StringBuilder(text.length());
        text.codePoints().forEach(c -> {
            if (Character.isDigit(c)) {
                result.append(Character.digit(c, 10));
            } else {
                result.appendCodePoint(c);
            }
        });
        return result.toString();
    }

    private static Map.Entry<String, String> words(String digits, String... words) {
        return Map.entry(digits, String.join("|", words));
    }
}
