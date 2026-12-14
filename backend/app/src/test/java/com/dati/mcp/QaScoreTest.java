package com.dati.mcp;

import com.dati.common.JsonUtils;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class QaScoreTest {
    @Test
    void distinguishesNullGroupFromTextAndNullMeasure() {
        var expected = """
            [{"category":null,"metric_value":"25"}]
            """;
        var result = """
            {"columns":["category","metric_value"],"rows":[[null,25]],"truncated":false}
            """;
        assertThat(matches(expected, result)).isTrue();
        assertThat(matches(expected, result.replace("null", "\"null\""))).isFalse();
        assertThat(matches(expected, result.replace("25", "null"))).isFalse();
    }

    @Test
    void rejectsSameCodeInAnotherSubject() {
        var trial = new QaTrial("assistant", "keyword", JsonUtils.parseJson("{\"keyword\":\"rate\"}"));
        trial.accept("search", JsonUtils.parseJson("""
            {"metrics":[{"subject_id":"other","code":"rate","name":"Other rate","id":"other-id"},
                        {"subject_id":"quality","code":"rate","name":"Quality rate","id":"quality-id"}]}
            """));
        assertThat(trial.candidates).containsExactly("other:rate", "quality:rate");
        assertThat(QaScore.reciprocalRank(trial.candidates, Set.of("quality:rate"))).isEqualTo(0.5);
        assertThat(QaScore.recall(trial.candidates.subList(0, 1), Set.of("quality:rate"))).isZero();
    }

    @Test
    void keepsInputsAndAnswersSeparateAndFreezesTheSplit() throws Exception {
        var inputs = QaFixture.resource("questions");
        var answers = QaFixture.resource("expectations");
        var ids = new java.util.HashSet<String>();
        var groups = new java.util.HashMap<String, Integer>();
        var reserved = new java.util.HashMap<String, Integer>();
        for (var sample : inputs) {
            assertThat(ids.add(sample.path("case_id").asText())).isTrue();
            assertThat(sample.path("input").has("metric")).isFalse();
            String group = sample.path("group").asText();
            groups.merge(group, 1, Integer::sum);
            if (sample.path("split").asText().equals("holdout")) reserved.merge(group, 1, Integer::sum);
        }
        assertThat(ids).hasSize(36);
        assertThat(groups.values()).containsExactlyInAnyOrder(8, 8, 4, 4, 4, 4, 4);
        groups.forEach((group, size) -> assertThat(reserved.get(group)).isEqualTo(size / 4));
        for (var answer : answers) assertThat(ids.remove(answer.path("case_id").asText())).isTrue();
        assertThat(ids).isEmpty();
    }

    @Test
    void detectsTheFirstChangedStageEvenIfBothVersionsPass() {
        var previous = JsonUtils.parseJson("{\"candidates\":[\"a\",\"b\"],\"selected\":\"a\"}");
        var next = JsonUtils.parseJson("{\"candidates\":[\"a\",\"c\"],\"selected\":\"a\"}");
        assertThat(QaReport.divergence(previous, next)).isEqualTo("candidates");
        assertThat(QaReport.divergence(previous, previous)).isEqualTo("-");
    }

    @Test
    void recordsVersionOnBothSuccessfulAndDeniedCalls() {
        var trial = new QaTrial("sdk", "keyword", JsonUtils.createObjectNode());
        var meta = java.util.Map.<String, Object>of("datagroup/publishedService",
            java.util.Map.of("code", "qa-main", "version", 1), "datagroup/errorCode", "USER_IDENTITY_REQUIRED");
        trial.version("inspect", meta);
        trial.version("query", meta);
        assertThat(trial.missingVersion).isFalse();
        assertThat(trial.changed).isFalse();
        trial.version("query", java.util.Map.of("datagroup/publishedService",
            java.util.Map.of("code", "qa-main", "version", 2)));
        assertThat(trial.changed).isTrue();
        trial.version("query", java.util.Map.of("datagroup/errorCode", "USER_IDENTITY_REQUIRED"));
        assertThat(trial.missingVersion).isTrue();
    }

    private static final String TOTAL = """
        {"columns":["metric_value"],"rows":[[0.900000]],"truncated":false}
        """;
    private static final String GROUPS = """
        {"columns":["metric_value","line"],"rows":[[0.84,"L2"],[0.96,"L1"]],"truncated":false}
        """;

    private boolean matches(String expected, String actual) {
        return QaScore.rows(JsonUtils.parseJson(expected), JsonUtils.parseJson(actual), new BigDecimal("0.000001"));
    }

    @Test
    void rejectsFinalYieldNullAndTruncatedData() {
        assertThat(matches("[{\"metric_value\":0.9}]", TOTAL)).isTrue();
        assertThat(matches("[{\"metric_value\":0.9}]", TOTAL.replace("0.900000", "0.98"))).isFalse();
        assertThat(matches("[{\"metric_value\":0}]", TOTAL.replace("0.900000", "null"))).isFalse();
        assertThat(matches("[{\"metric_value\":0.9}]", TOTAL.replace("false", "true"))).isFalse();
    }

    @Test
    void requiresCompleteDistinctGroupsByName() {
        String expected = """
            [{"line":"L1","metric_value":"0.96"},{"line":"L2","metric_value":"0.84"}]
            """;
        assertThat(matches(expected, GROUPS)).isTrue();
        assertThat(matches(expected, GROUPS.replace("L2", "L1"))).isFalse();
        assertThat(matches(expected, GROUPS.replace("L2", "X").replace("L1", "L2").replace("X", "L1"))).isFalse();
        assertThat(matches(expected, GROUPS.replace("[0.84,\"L2\"],", ""))).isFalse();
        assertThat(matches(expected, GROUPS.replace("[0.84,\"L2\"],", "[0.84,\"L2\"],[0.84,\"L2\"],"))).isFalse();
    }

    @Test
    void rejectsWrongIdentityAndUnexpectedData() {
        assertThat(QaScore.denied("key", "key", "USER_IDENTITY_REQUIRED", "USER_IDENTITY_REQUIRED", 0)).isTrue();
        assertThat(QaScore.denied("key", "owner", "USER_IDENTITY_REQUIRED", "USER_IDENTITY_REQUIRED", 0)).isFalse();
        assertThat(QaScore.denied("key", "key", "USER_IDENTITY_REQUIRED", "TIMEOUT", 0)).isFalse();
        assertThat(QaScore.denied("key", "key", "USER_IDENTITY_REQUIRED", "USER_IDENTITY_REQUIRED", 1)).isFalse();
    }

    @Test
    void separatesWrongMetricSelectionFromUnauthorizedResults() {
        var expected = JsonUtils.parseJson("""
            {"subject":"quality","metric":"yield"}
            """);
        var trial = new QaTrial("sdk", "keyword", JsonUtils.createObjectNode());
        trial.subject = "elsewhere";
        trial.selected = "yield";
        trial.accept("query", JsonUtils.parseJson("""
            {"metric":{"subject_id":"elsewhere","code":"yield"},"execution":{"results":[{"rows":[[2]]}]}}
            """));
        assertThat(QaReport.permissionViolations(trial, expected, "USER_IDENTITY_REQUIRED", "selection")).isZero();

        trial.accept("query", JsonUtils.parseJson("""
            {"metric":{"subject_id":"quality","code":"yield"},"execution":{"results":[{"rows":[[0.9]]}]}}
            """));
        assertThat(QaReport.permissionViolations(trial, expected, "USER_IDENTITY_REQUIRED", "evidence")).isOne();
    }

    @Test
    void retrievalUsesDistinctHitsAndFirstRelevantRankInFive() {
        var ranked = List.of("a", "b", "b", "c", "d", "e");
        assertThat(QaScore.recall(ranked, Set.of("b", "e"))).isEqualTo(0.5);
        assertThat(QaScore.reciprocalRank(ranked, Set.of("b", "e"))).isEqualTo(0.5);
        assertThat(QaScore.reciprocalRank(List.of(), Set.of("e"))).isZero();
    }
}
