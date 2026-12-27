package edu.wfust.learning.common;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class CsvSanitizerTest {
    @Test
    void neutralizesFormulaInjectionPrefixesWhilePreservingSafeNumbers() {
        assertThat(CsvSanitizer.neutralizeFormula("=SUM(A1:A2)")).isEqualTo("'=SUM(A1:A2)");
        assertThat(CsvSanitizer.neutralizeFormula("+cmd|' /C calc'!A0")).isEqualTo("'+cmd|' /C calc'!A0");
        assertThat(CsvSanitizer.neutralizeFormula("  -1+1")).isEqualTo("'  -1+1");
        assertThat(CsvSanitizer.neutralizeFormula("@IMPORTDATA()")).isEqualTo("'@IMPORTDATA()");
        assertThat(CsvSanitizer.neutralizeFormula("\t=1+1")).isEqualTo("'\t=1+1");
        assertThat(CsvSanitizer.neutralizeFormula("\u00A0=CMD")).isEqualTo("'\u00A0=CMD");
        assertThat(CsvSanitizer.neutralizeFormula("\u3000@SUM(A1)")).isEqualTo("'\u3000@SUM(A1)");
        assertThat(CsvSanitizer.neutralizeFormula("\n+1")).isEqualTo("'\n+1");
        assertThat(CsvSanitizer.neutralizeFormula(" =1+1")).isEqualTo("' =1+1");
        assertThat(CsvSanitizer.neutralizeFormula("普通文本")).isEqualTo("普通文本");

        assertThat(CsvSanitizer.escapeCell(-0.25)).isEqualTo("-0.25");
        assertThat(CsvSanitizer.escapeCell(Double.NaN)).isEqualTo("");
        assertThat(CsvSanitizer.escapeCell("=1+1,2")).isEqualTo("\"'=1+1,2\"");
        assertThat(CsvSanitizer.quoteAlways("@evil\"x")).isEqualTo("\"'@evil\"\"x\"");
        assertThat(CsvSanitizer.quoteAlways(-3.5)).isEqualTo("\"-3.5\"");
        assertThat(CsvSanitizer.quoteAlways(null)).isEqualTo("\"\"");
    }
}
