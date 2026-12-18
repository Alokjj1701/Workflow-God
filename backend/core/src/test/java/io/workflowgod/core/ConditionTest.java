package io.workflowgod.core;

import io.workflowgod.core.expr.Condition;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ConditionTest {

    private static boolean test(String condition, Map<String, Object> answers) {
        return Condition.parse(condition).test(answers);
    }

    @Test
    void comparesNumbersWhateverTheirJavaType() {
        assertThat(test("budget_amount > 1000000", Map.of("budget_amount", 2_500_000))).isTrue();
        assertThat(test("budget_amount > 1000000", Map.of("budget_amount", new BigDecimal("999999.99")))).isFalse();
        assertThat(test("budget_amount >= 1_000_000", Map.of("budget_amount", 1000000L))).isTrue();
        assertThat(test("budget_amount = 10", Map.of("budget_amount", new BigDecimal("10.00")))).isTrue();
    }

    @Test
    void combinesWithAndOrNotAndBrackets() {
        Map<String, Object> a = Map.of("budget_amount", 2_000_000, "department", "Engineering", "security_signoff", false);
        assertThat(test("budget_amount > 1000000 and department = \"Engineering\"", a)).isTrue();
        assertThat(test("department = 'Sales' or not security_signoff", a)).isTrue();
        assertThat(test("not (budget_amount > 1 and department = \"Engineering\")", a)).isFalse();
    }

    @Test
    void emptyAnswersAreOnlyEqualToNull() {
        Map<String, Object> a = new HashMap<>();
        a.put("risk_notes", null);
        assertThat(test("budget_amount > 0", a)).isFalse();
        assertThat(test("budget_amount < 0", a)).isFalse();
        assertThat(test("risk_notes = null", a)).isTrue();
        assertThat(test("risk_notes != empty", Map.of("risk_notes", "x"))).isTrue();
        assertThat(test("risk_notes = null", Map.of("risk_notes", ""))).isTrue();
    }

    @Test
    void comparesDatesAsText() {
        assertThat(test("start_date < \"2027-03-01\"", Map.of("start_date", "2027-02-01"))).isTrue();
    }

    @Test
    void listsTheFieldsItReads() {
        assertThat(Condition.parse("a > 1 and (b = 'x' or not c)").fieldKeys()).containsExactly("a", "b", "c");
    }

    @Test
    void explainsMistakesPlainly() {
        assertThatThrownBy(() -> Condition.parse("budget_amount >")).hasMessageContaining("missing");
        assertThatThrownBy(() -> Condition.parse("(a = 1")).hasMessageContaining("closing bracket");
        assertThatThrownBy(() -> Condition.parse("a = 'x")).hasMessageContaining("quote");
        assertThatThrownBy(() -> Condition.parse("a = 1 b")).hasMessageContaining("Unexpected");
        assertThatThrownBy(() -> Condition.parse("System.exit(1)")).isInstanceOf(Condition.ConditionException.class);
    }
}
