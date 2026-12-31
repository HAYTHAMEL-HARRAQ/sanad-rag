package dev.sanad.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class LanguageTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            Combien de temps garder les données ? | FR
            Quel budget de formation ?            | FR
            How long is the sabbatical?           | EN
            Password length?                      | EN
            ما هو الحد الأدنى لطول كلمة المرور؟    | AR
            ما هو طول challenge nonce؟            | AR
            كل كم سنة سيتم تحديث قائمة OWASP API Security Top 10؟ | AR
            """)
    void detectsTheLanguageOfAShortQuestion(String text, Language expected) {
        assertThat(Language.detect(text)).isEqualTo(expected);
    }
}
