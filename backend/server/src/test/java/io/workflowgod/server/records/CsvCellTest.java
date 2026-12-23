package io.workflowgod.server.records;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class CsvCellTest {

    @Test
    void textThatLooksLikeAFormulaStaysText() {
        assertThat(Export.cell("=HYPERLINK(\"http://x\")")).isEqualTo("\"'=HYPERLINK(\"\"http://x\"\")\"");
        assertThat(Export.cell("+91 98")).isEqualTo("'+91 98");
        assertThat(Export.cell("-5")).isEqualTo("'-5");
        assertThat(Export.cell("@SUM(A1)")).isEqualTo("'@SUM(A1)");
    }

    @Test
    void commasQuotesAndLinesAreQuoted() {
        assertThat(Export.cell("Acme, Inc")).isEqualTo("\"Acme, Inc\"");
        assertThat(Export.cell("two\nlines")).isEqualTo("\"two\nlines\"");
        assertThat(Export.cell("plain")).isEqualTo("plain");
        assertThat(Export.cell(null)).isEmpty();
    }
}
