package dev.sanad.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class RtlLineTest {

    @Test
    void readsArabicFromRightToLeft() {
        assertThat(read("م", "ل", "ا", "س")).isEqualTo("سالم");
    }

    @Test
    void keepsLatinWordsAndNumbersInTheirOwnOrder() {
        // On the page, from left to right: "4.0 SVSA راد" with the Latin run readable as is
        assertThat(read("A", "S", "V", "S", " ", "4", ".", "0", " ", "ر", "ا", "د")).isEqualTo("دار ASVS 4.0");
    }

    @Test
    void keepsTheLettersOfALigatureTogether() {
        assertThat(read("م", "لا", "س")).isEqualTo("سلام");
    }

    @Test
    void mirrorsBracketsStoredAsDrawn() {
        assertThat(read("(", "C", "6", ")", " ", "ر", "ا", "د")).isEqualTo("دار (C6)");
    }

    @Test
    void leavesABracketOpenedOnThePreviousLine() {
        assertThat(read("ة", "ق", "ث", "(", " ", ")", "ة", "ي", "ر", "س")).isEqualTo("سرية) (ثقة");
    }

    private static String read(String... glyphs) {
        return RtlLine.toReadingOrder(List.of(glyphs));
    }
}
