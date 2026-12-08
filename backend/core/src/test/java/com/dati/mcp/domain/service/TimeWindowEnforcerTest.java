package com.dati.mcp.domain.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.dati.db.analysis.SqlAnalyzer;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TimeWindowEnforcerTest {

    private static final Map<String, TimeWindowEnforcer.Rule> RULES = Map.of(
        "t_barcode", new TimeWindowEnforcer.Rule("t_barcode", "FCreateTime", 31));

    @Test
    @DisplayName("rejects unfiltered queries on rule-marked tables")
    void rejectsUnfiltered() {
        List<TimeWindowEnforcer.Violation> violations =
            TimeWindowEnforcer.check("SELECT FType, COUNT(*) FROM t_barcode GROUP BY FType", RULES);
        assertThat(violations).hasSize(1);
        assertThat(violations.get(0).timeColumn()).isEqualTo("FCreateTime");
    }

    @Test
    @DisplayName("rejects one-sided time filters")
    void rejectsOneSided() {
        assertThat(TimeWindowEnforcer.check(
            "SELECT * FROM t_barcode WHERE FCreateTime >= '2025-09-01'", RULES)).hasSize(1);
    }

    @Test
    @DisplayName("accepts bounded literal ranges within the limit")
    void acceptsBoundedRange() {
        assertThat(TimeWindowEnforcer.check(
            "SELECT * FROM t_barcode WHERE FCreateTime >= '2025-09-01' AND FCreateTime < '2025-09-20'", RULES))
            .isEmpty();
    }

    @Test
    @DisplayName("rejects ranges wider than the configured maximum")
    void rejectsWideRange() {
        assertThat(TimeWindowEnforcer.check(
            "SELECT * FROM t_barcode WHERE FCreateTime >= '2025-01-01' AND FCreateTime < '2025-09-01'", RULES))
            .hasSize(1);
    }

    @Test
    @DisplayName("accepts BETWEEN bounds")
    void acceptsBetween() {
        assertThat(TimeWindowEnforcer.check(
            "SELECT * FROM t_barcode WHERE FCreateTime BETWEEN '2025-09-01' AND '2025-09-10'", RULES))
            .isEmpty();
    }

    @Test
    @DisplayName("accepts bounded filters inside subqueries")
    void acceptsSubqueryFilter() {
        assertThat(TimeWindowEnforcer.check(
            "SELECT * FROM (SELECT * FROM t_barcode WHERE FCreateTime >= '2025-09-01' AND FCreateTime < '2025-09-05') t",
            RULES)).isEmpty();
    }

    @Test
    @DisplayName("passes non-literal bounds without width validation")
    void passesNonLiteralBounds() {
        assertThat(TimeWindowEnforcer.check(
            "SELECT * FROM t_barcode WHERE FCreateTime >= DATE_SUB(NOW(), INTERVAL 1 DAY) AND FCreateTime < NOW()",
            RULES)).isEmpty();
    }

    @Test
    @DisplayName("rejects bounds hidden behind OR branches")
    void rejectsOrBranches() {
        assertThat(TimeWindowEnforcer.check(
            "SELECT * FROM t_barcode WHERE FType = 'X' OR (FCreateTime >= '2025-09-01' AND FCreateTime < '2025-09-05')",
            RULES)).hasSize(1);
    }

    @Test
    @DisplayName("rejects NOT BETWEEN as it admits rows outside the range")
    void rejectsNotBetween() {
        assertThat(TimeWindowEnforcer.check(
            "SELECT * FROM t_barcode WHERE FCreateTime NOT BETWEEN '2025-09-01' AND '2025-09-10'", RULES))
            .hasSize(1);
    }

    @Test
    @DisplayName("credits bounded filters on UPDATE statements")
    void creditsUpdateWhere() {
        assertThat(TimeWindowEnforcer.check(
            "UPDATE t_barcode SET FType = 'X' WHERE FCreateTime >= '2025-09-01' AND FCreateTime < '2025-09-05'",
            RULES)).isEmpty();
    }

    @Test
    @DisplayName("rejects unfiltered DELETE statements")
    void rejectsUnfilteredDelete() {
        assertThat(TimeWindowEnforcer.check("DELETE FROM t_barcode WHERE FType = 'X'", RULES)).hasSize(1);
    }

    @Test
    @DisplayName("Placeholder indexes exclude question marks in string literals")
    void ignoresLiteralQuestionMarks() {
        var parsed = SqlAnalyzer.parse(
            "SELECT '?' FROM t_barcode WHERE FCreateTime >= ? AND FCreateTime < ?");
        assertThat(TimeWindowEnforcer.check(parsed.statements(), List.of("2025-09-01", "2025-09-05"), RULES))
            .isEmpty();
    }

    @Test
    @DisplayName("Rejects wide ranges when bounds arrive as parameters")
    void rejectsWideBoundRange() {
        var parsed = SqlAnalyzer.parse(
            "SELECT * FROM t_barcode WHERE FCreateTime >= ? AND FCreateTime < ?");
        assertThat(TimeWindowEnforcer.check(parsed.statements(), List.of("2025-01-01", "2025-12-01"), RULES))
            .hasSize(1);
    }

    @Test
    @DisplayName("Quoted bound text does not affect time-window validation")
    void ignoresQuotedBoundText() {
        var parsed = SqlAnalyzer.parse(
            "SELECT * FROM t_barcode WHERE FType = ? AND FCreateTime BETWEEN ? AND ?");
        assertThat(TimeWindowEnforcer.check(parsed.statements(), List.of("O'Reilly", "2025-01-01", "2025-12-01"), RULES))
            .hasSize(1);
    }

    @Test
    @DisplayName("Accepts aliased bounds bound as LocalDateTime parameters within the limit")
    void acceptsLocalDateTimeBounds() {
        var parsed = SqlAnalyzer.parse(
            "SELECT COUNT(*) FROM app.t_barcode f WHERE f.FCreateTime >= ? AND f.FCreateTime < ?");
        assertThat(TimeWindowEnforcer.checkSelect(parsed.statements().get(0),
            List.of(LocalDateTime.of(2025, 9, 1, 0, 0), LocalDateTime.of(2025, 9, 2, 0, 0)), RULES))
            .isEmpty();
    }

    @Test
    @DisplayName("Rejects LocalDateTime parameter ranges wider than the limit")
    void rejectsWideLocalDateTimeBounds() {
        var parsed = SqlAnalyzer.parse(
            "SELECT COUNT(*) FROM app.t_barcode f WHERE f.FCreateTime >= ? AND f.FCreateTime < ?");
        assertThat(TimeWindowEnforcer.checkSelect(parsed.statements().get(0),
            List.of(LocalDateTime.of(2025, 1, 1, 0, 0), LocalDateTime.of(2025, 9, 1, 0, 0)), RULES))
            .hasSize(1);
    }

    @Test
    @DisplayName("Accepts UNIX_TIMESTAMP bounds bound as epoch seconds within the limit")
    void acceptsUnixTimestampEpochBounds() {
        var parsed = SqlAnalyzer.parse(
            "SELECT COUNT(*) FROM app.t_barcode f WHERE UNIX_TIMESTAMP(f.FCreateTime) >= ? AND UNIX_TIMESTAMP(f.FCreateTime) < ?");
        assertThat(TimeWindowEnforcer.checkSelect(parsed.statements().get(0),
            List.of(new BigDecimal("1756656000"), new BigDecimal("1757260800")), RULES))
            .isEmpty();
    }

    @Test
    @DisplayName("Rejects UNIX_TIMESTAMP epoch-second ranges wider than the limit")
    void rejectsWideUnixTimestampEpochBounds() {
        var parsed = SqlAnalyzer.parse(
            "SELECT COUNT(*) FROM app.t_barcode f WHERE UNIX_TIMESTAMP(f.FCreateTime) >= ? AND UNIX_TIMESTAMP(f.FCreateTime) < ?");
        assertThat(TimeWindowEnforcer.checkSelect(parsed.statements().get(0),
            List.of(new BigDecimal("1735660800"), new BigDecimal("1756656000")), RULES))
            .hasSize(1);
    }

    @Test
    @DisplayName("Measures literal epoch seconds compared against UNIX_TIMESTAMP")
    void measuresLiteralUnixTimestampBounds() {
        assertThat(checkSelect(
            "SELECT * FROM t_barcode WHERE UNIX_TIMESTAMP(FCreateTime) BETWEEN 1756656000 AND 1757260800", List.of()))
            .isEmpty();
        assertThat(checkSelect(
            "SELECT * FROM t_barcode WHERE UNIX_TIMESTAMP(FCreateTime) >= 1735660800 AND UNIX_TIMESTAMP(FCreateTime) < 1756656000",
            List.of())).hasSize(1);
        assertThat(checkSelect(
            "SELECT * FROM t_barcode WHERE UNIX_TIMESTAMP(FCreateTime) >= 1756656000 AND UNIX_TIMESTAMP(FCreateTime) < 99999999999999999999",
            List.of())).hasSize(1);
    }

    @Test
    @DisplayName("Rejects UNIX_TIMESTAMP bind values outside the epoch-second range")
    void rejectsOutOfRangeUnixTimestampBounds() {
        String sql = "SELECT COUNT(*) FROM t_barcode f WHERE UNIX_TIMESTAMP(f.FCreateTime) >= ? AND UNIX_TIMESTAMP(f.FCreateTime) < ?";
        assertThat(checkSelect(sql, List.of(
            new BigInteger("-18446744071952895616"), new BigInteger("18446744075466812416")))).hasSize(1);
        assertThat(checkSelect(sql, List.of(-Long.MAX_VALUE, Long.MAX_VALUE))).hasSize(1);
        assertThat(checkSelect(sql, List.of(Double.NaN, Double.POSITIVE_INFINITY))).hasSize(1);
    }

    @Test
    @DisplayName("Keeps the tightest bounds when a wider BETWEEN follows a narrow range")
    void keepsTightestBoundsAcrossBetween() {
        assertThat(checkSelect("SELECT * FROM t_barcode WHERE FCreateTime >= '2025-09-01' AND FCreateTime < '2025-09-02'"
            + " AND FCreateTime BETWEEN '2025-01-01' AND '2025-09-01'", List.of())).isEmpty();
        assertThat(checkSelect("SELECT * FROM t_barcode WHERE FCreateTime >= '2025-09-01' AND FCreateTime < '2025-09-02'"
            + " AND UNIX_TIMESTAMP(FCreateTime) BETWEEN 1735660800 AND 1756656000", List.of())).isEmpty();
    }

    @Test
    @DisplayName("Rejects ranges whose bounds mix wall-clock literals and epoch seconds")
    void rejectsMixedTimeBases() {
        assertThat(checkSelect(
            "SELECT * FROM t_barcode WHERE FCreateTime >= '2025-09-01' AND UNIX_TIMESTAMP(FCreateTime) < 1756742400",
            List.of())).hasSize(1);
    }

    @Test
    @DisplayName("Counts fractional epoch bounds toward the range width")
    void countsFractionalEpochBounds() {
        String sql = "SELECT COUNT(*) FROM t_barcode f WHERE UNIX_TIMESTAMP(f.FCreateTime) >= ? AND UNIX_TIMESTAMP(f.FCreateTime) < ?";
        assertThat(checkSelect(sql, List.of(new BigDecimal("1756656000"), new BigDecimal("1759334400")))).isEmpty();
        assertThat(checkSelect(sql, List.of(new BigDecimal("1756656000"), new BigDecimal("1759334400.5")))).hasSize(1);
        assertThat(checkSelect(sql, List.of(new BigDecimal("1756655999.5"), new BigDecimal("1759334400")))).hasSize(1);
    }

    private static List<TimeWindowEnforcer.Violation> checkSelect(String sql, List<?> params) {
        return TimeWindowEnforcer.checkSelect(SqlAnalyzer.parse(sql).statements().get(0), params, RULES);
    }

    @Test
    @DisplayName("passes queries when no rules configured")
    void passesWithoutRules() {
        assertThat(TimeWindowEnforcer.check("SELECT * FROM t_barcode", Map.of())).isEmpty();
    }
}
