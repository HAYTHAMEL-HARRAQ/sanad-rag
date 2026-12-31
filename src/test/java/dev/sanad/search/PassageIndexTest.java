package dev.sanad.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import dev.sanad.TestSettings;
import dev.sanad.ingest.Box;
import dev.sanad.ingest.Chunk;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PassageIndexTest {

    @TempDir
    Path directory;
    private PassageIndex index;

    @BeforeEach
    void fill() throws IOException {
        index = new PassageIndex(TestSettings.in(directory));
        index.put("handbook", List.of(chunk(1, 0, "Employees accrue vacation days every month."),
                chunk(2, 1, "Les mots de passe doivent être hachés.")), List.of(vector(1, 0), vector(0.6f, 0.8f)));
        index.put("standard", List.of(chunk(5, 0, "يجب ألا يقل طول كلمة المرور عن 12 حرفا")), List.of(vector(0, 1)));
    }

    @AfterEach
    void close() throws IOException {
        index.close();
    }

    @Test
    void keywordsMatchOtherFormsOfAWordInEachLanguage() {
        assertThat(index.searchKeywords("vacations", 5)).extracting(Passage::page).containsExactly(1);
        assertThat(index.searchKeywords("hacher un mot", 5)).extracting(Passage::page).containsExactly(2);
        assertThat(index.searchKeywords("كلمات مرور", 5)).extracting(Passage::documentId).containsExactly("standard");
    }

    @Test
    void vectorScoresAreCosineSimilarities() {
        List<Passage> found = index.searchVectors(vector(1, 0), 5);

        assertThat(found).extracting(Passage::position).startsWith(0, 1);
        assertThat(found.get(1).score()).isCloseTo(0.6, within(0.001));
    }

    @Test
    void hybridPrefersAPassageFoundByBoth() {
        assertThat(index.searchBoth("mots de passe", vector(0.7f, 0.714f), 3).getFirst().page()).isEqualTo(2);
    }

    @Test
    void replacesAndRemovesDocuments() {
        index.put("handbook", List.of(chunk(9, 0, "Parking is free.")), List.of(vector(1, 0)));
        assertThat(index.searchKeywords("vacation", 5)).isEmpty();

        index.remove("handbook");
        assertThat(index.searchKeywords("parking", 5)).isEmpty();
    }

    @Test
    void keepsTheBoxesOfAPassage() {
        assertThat(index.searchKeywords("vacation", 1).getFirst().boxes()).containsExactly(new Box(1.5f, 2, 3, 4));
    }

    private static Chunk chunk(int page, int position, String text) {
        return new Chunk(page, position, text, List.of(new Box(1.5f, 2, 3, 4)));
    }

    private static float[] vector(float... values) {
        return values;
    }
}
