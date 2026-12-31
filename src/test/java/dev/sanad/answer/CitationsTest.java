package dev.sanad.answer;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class CitationsTest {

    @Test
    void splitsGroupedMarksAndDropsUnknownPassages() {
        assertThat(Citations.clean("Yes [1, 3]. No [7].", 5)).isEqualTo("Yes [1][3]. No .");
    }

    @Test
    void joinsAMarkAloneOnItsLineToTheSentenceBefore() {
        assertThat(Citations.clean("Only the DINUM. [2]\n[1]", 5)).isEqualTo("Only the DINUM. [2] [1]");
        assertThat(Citations.clean("One [1].\nTwo [2].", 5)).isEqualTo("One [1].\nTwo [2].");
    }

    @Test
    void readsArabicDigits() {
        String clean = Citations.clean("المدة ٧٢ ساعة [٢]", 5);

        assertThat(clean).isEqualTo("المدة 72 ساعة [2]");
        assertThat(Citations.numbers(clean)).containsExactly(2);
    }

    @Test
    void reportsNumbersMissingFromTheCitedPassage() {
        assertThat(Citations.unverifiedNumbers("It is 90 days [1].", "within 72 hours")).containsExactly("90");
        assertThat(Citations.unverifiedNumbers("It is 72 hours [1].", "within 72 hours")).isEmpty();
    }

    @Test
    void comparesNumbersWhateverTheirSeparator() {
        assertThat(Citations.unverifiedNumbers("Le budget est de 4 000 $ [1].", "budget of $4,000")).isEmpty();
        assertThat(Citations.unverifiedNumbers("100000 [1]", "لا يقل عن 100،000 تكرار")).isEmpty();
    }

    @Test
    void acceptsNumbersWrittenAsWords() {
        assertThat(Citations.unverifiedNumbers("3 jours [1]", "up to three consecutive days")).isEmpty();
    }
}
