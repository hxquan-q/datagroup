package com.dati.semantic.domain.model;

import com.dati.common.JsonUtils;
import com.dati.mcp.server.pojo.JoinCheck;
import com.dati.semantic.domain.model.AssistantArtifacts.MetricEvidence;
import com.dati.semantic.domain.model.AssistantArtifacts.Persisted;
import com.dati.semantic.domain.model.AssistantArtifacts.QueryKind;
import com.dati.semantic.domain.model.AssistantArtifacts.QueryReference;
import com.dati.semantic.domain.model.AssistantArtifacts.QueryResult;
import com.dati.semantic.domain.model.AssistantArtifacts.SqlEvidence;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class AssistantArtifactsTest {

    @Test
    void sqlAndMetricResultsFollowTheClientContract() {
        var evidence = new SqlEvidence("SELECT 1", "Shop", List.of("shop.orders"), "2026-12-29T00:00:00Z", 50, 3, JoinCheck.not_needed);
        var sql = new QueryResult(QueryKind.sql, List.of("n"), List.of(List.of(1)), false, false, null, evidence);
        var metric = new QueryResult(List.of("n"), List.of(List.of(2)), false, false,
            new MetricEvidence("Yield", "fpy", 1, 3, "UTC", "month", List.of(), Map.of()));
        var secret = Map.<String, Object>of("data_source_id", "ds", "sql", "SELECT 1");
        var artifacts = new AssistantArtifacts(List.of(), List.of(sql, metric), List.of(
            new QueryReference("q1", QueryKind.sql, "service", "s1", secret),
            new QueryReference("q2", "service", "s1", Map.of("metric", "m1", "arguments", Map.of("line", "L1")))));

        var json = JsonUtils.parseJson(JsonUtils.toJson(artifacts.forClient()));

        assertThat(json.path("results").path(0).toString()).isEqualTo(JsonUtils.parseJson("""
            {"kind":"sql","columns":["n"],"rows":[[1]],"truncated":false,"row_filtered":false,"evidence":null,
             "sql_evidence":{"sql":"SELECT 1","data_source_name":"Shop","tables":["shop.orders"],
             "executed_at":"2026-12-29T00:00:00Z","row_limit":50,"service_version":3,"join_check":"not_needed"}}
            """).toString());
        assertThat(json.path("results").path(1).path("kind").asText()).isEqualTo("metric");
        assertThat(json.path("results").path(1).path("evidence").path("time_grain").asText()).isEqualTo("month");
        assertThat(json.path("results").path(1).path("sql_evidence").isNull()).isTrue();
        assertThat(json.path("queries").path(0)).isEqualTo(JsonUtils.parseJson(
            "{\"id\":\"q1\",\"kind\":\"sql\",\"service_id\":\"service\",\"subject_id\":\"s1\",\"arguments\":{}}"));
        assertThat(json.path("queries").path(1)).isEqualTo(JsonUtils.parseJson(
            "{\"id\":\"q2\",\"kind\":\"metric\",\"service_id\":\"service\",\"subject_id\":\"s1\",\"arguments\":{\"metric\":\"m1\"}}"));
        assertThat(JsonUtils.fromJson(JsonUtils.toJson(artifacts.persisted()), Persisted.class)).isEqualTo(artifacts.persisted());
    }

    @Test
    void storedJsonWithoutAKindReadsAsAMetric() {
        var stored = JsonUtils.fromJson("""
            {"sources":[],"results":[{"columns":["n"],"rows":[[1]],"truncated":false,"row_filtered":false,"evidence":null}],
             "queries":[{"id":"q","service_id":"service","subject_id":"s1","arguments":{"metric":"m1"}}]}
            """, Persisted.class);
        assertThat(stored.results().getFirst().kind()).isEqualTo(QueryKind.metric);
        assertThat(stored.queries().getFirst().kind()).isEqualTo(QueryKind.metric);
        assertThat(stored.view().queries().getFirst().arguments()).isEqualTo(Map.of("metric", "m1"));
    }

    @Test
    void aReferenceWithoutAMetricStillReachesTheClient() {
        var arguments = new HashMap<String, Object>();
        arguments.put("metric", null);
        var artifacts = new AssistantArtifacts(List.of(), List.of(), List.of(
            new QueryReference("a", "service", "s1", arguments), new QueryReference("b", "service", "s1", null)));
        assertThat(artifacts.forClient().queries()).allSatisfy(query -> assertThat(query.arguments()).isEmpty());
    }
}
