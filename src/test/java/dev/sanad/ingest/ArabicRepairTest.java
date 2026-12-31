package dev.sanad.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ArabicRepairTest {

    @Test
    void readsAMisplacedAlefMaqsuraAsJeem() {
        assertThat(ArabicRepair.repair("وىود حد أدنى")).isEqualTo("وجود حد أدنى");
    }

    @Test
    void completesCutPrepositions() {
        assertThat(ArabicRepair.repair("الوصول إل النظام وعل المستوى")).isEqualTo("الوصول إلى النظام وعلى المستوى");
    }

    @Test
    void leavesCorrectWordsAlone() {
        String text = "على المطورين الرجوع إلى المعيار علم إلا";
        assertThat(ArabicRepair.repair(text)).isEqualTo(text);
    }

    @Test
    void removesVowelMarksTatweelAndPresentationForms() {
        assertThat(ArabicRepair.repair("ﻻ يَقِلّ عـــن")).isEqualTo("لا يقل عن");
    }
}
