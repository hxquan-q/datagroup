package com.dati.common;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("ColumnText tests")
class ColumnTextTest {

    @Test
    @DisplayName("truncates to the column width without splitting a surrogate pair")
    void truncatesWithoutSplittingSurrogatePair() {
        assertThat(ColumnText.fit("aé😀bc", 3)).isEqualTo("aé");
        assertThat(ColumnText.fit("abc", 2)).isEqualTo("ab");
    }

    @Test
    @DisplayName("removes NUL characters and unpaired surrogates")
    void removesNulAndUnpairedSurrogates() {
        assertThat(ColumnText.fit("a\0b" + (char) 0xD83D + "c\uDFFDd", 10)).isEqualTo("abcd");
    }

    @Test
    @DisplayName("keeps ordinary text and null unchanged")
    void keepsOrdinaryTextAndNull() {
        assertThat(ColumnText.fit(null, 10)).isNull();
        assertThat(ColumnText.fit("  a b  ", 10)).isEqualTo("  a b  ");
    }

    @Test
    @DisplayName("fitWithoutControls drops control characters but keeps spaces")
    void fitWithoutControlsKeepsSpaces() {
        assertThat(ColumnText.fitWithoutControls(" foo\t\n" + (char) 0x85 + " ", 20)).isEqualTo(" foo ");
        assertThat(ColumnText.fitWithoutControls(" foo ", 20)).isEqualTo(" foo ");
    }
}
