package dev.sanad.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

/** On the real documents: this is where Arabic extraction goes wrong. */
class PdfReaderTest {

    private static final Path CORPUS = Path.of("corpus/pdf");
    private final PdfReader reader = new PdfReader();

    @Test
    void repairsAFontThatMapsJeemToAlefMaqsura() throws IOException {
        String page = text(reader.read(CORPUS.resolve("owasp-asvs-4.0.3-ar.pdf")), 15);

        assertThat(page).contains("دور اختبارات الاختراق").contains("يتطلب وجود عنصرين").contains("الوصول إلى الشيفرة المصدرية");
    }

    @Test
    void keepsTheWordOrderOfJustifiedArabicLines() throws IOException {
        String page = text(reader.read(CORPUS.resolve("owasp-api-security-top-10-2019-ar.pdf")), 13);

        assertThat(page).contains("• يجب ان تكون على دراية بجميع طرق و آليات المصادقة");
    }

    @Test
    void readsFrenchWithBoxesInsideThePage() throws IOException {
        List<PageText> pages = reader.read(CORPUS.resolve("cnil-guide-rgpd-developpement.pdf"));

        assertThat(text(pages, 31)).contains("CNIL dans les 72 heures");
        assertThat(pages.get(30).lines()).allSatisfy(line -> {
            assertThat(line.box().x()).isBetween(0f, 612f);
            assertThat(line.box().y()).isBetween(0f, 842f);
        });
    }

    private static String text(List<PageText> pages, int number) {
        return pages.get(number - 1).text();
    }
}
