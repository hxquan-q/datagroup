package com.dati;

import com.dati.auth.authentication.User;
import com.dati.base.RequestContext;
import com.dati.semantic.domain.SemanticEntityType;
import com.dati.semantic.domain.service.DbtImportService;
import com.dati.semantic.domain.service.MetricService;
import com.dati.semantic.search.SemanticSearchEngine;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:dbt-index;MODE=MySQL;DB_CLOSE_DELAY=-1")
@ActiveProfiles("test")
class DbtMetricIndexTransactionTest {
    private static final String SUBJECT = "import-subject";
    private static final String YAML = """
        semantic_models:
          - name: stations
            model: factory.stations
            measures:
              - {name: station_count, agg: count, expr: 1}
        metrics:
          - {name: stations_total, type: simple, type_params: {measure: station_count}}
        """;

    @Autowired private DbtImportService imports;
    @Autowired private MetricService metrics;
    @Autowired private SemanticSearchEngine search;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PlatformTransactionManager transactions;

    @Test
    void dbtAndManualDraftChangesReachSearchOnlyAfterCommit() {
        jdbc.update("""
            insert into subject (id, datasource_id, name, created_by, created_at, updated_at)
            values ('import-subject', 'import-source', 'Assembly', 'import-user', current_timestamp, current_timestamp)
            """);
        jdbc.update("""
            insert into table_info (id, data_source_id, table_schema, name, created_at, updated_at)
            values ('import-table', 'import-source', 'factory', 'stations', current_timestamp, current_timestamp)
            """);
        jdbc.update("""
            insert into subject_table (id, subject_id, table_id, created_at, updated_at)
            values ('import-link', 'import-subject', 'import-table', current_timestamp, current_timestamp)
            """);

        var user = new User();
        user.setId("import-user");
        user.setName("import-user");
        RequestContext.setUser(user);
        try {
            var transaction = new TransactionTemplate(transactions);
            transaction.executeWithoutResult(status -> {
                apply(YAML);
                assertThat(metrics.getMetricsBySubjectIds(List.of(SUBJECT))).hasSize(1);
                status.setRollbackOnly();
            });
            assertThat(metrics.getMetricsBySubjectIds(List.of(SUBJECT))).isEmpty();
            assertThat(hits("stations_total")).isZero();

            apply(YAML);
            var committed = metrics.getMetricsBySubjectIds(List.of(SUBJECT)).getFirst();
            assertThat(hits("stations_total")).isOne();
            transaction.executeWithoutResult(status -> {
                apply(YAML.replace("name: stations_total", "name: stations_total, label: Uncommitted label"));
                assertThat(hits("uncommitted")).isZero();
                metrics.deleteMetric(committed.getId());
                status.setRollbackOnly();
            });
            assertThat(metrics.getMetricsBySubjectIds(List.of(SUBJECT))).singleElement()
                .satisfies(restored -> assertThat(restored.getRevision()).isEqualTo(committed.getRevision()));
            assertThat(hits("uncommitted")).isZero();
            assertThat(hits("stations_total")).isOne();

            metrics.deleteMetric(committed.getId());
            assertThat(hits("stations_total")).isZero();
        } finally {
            RequestContext.clear();
        }
    }

    private void apply(String yaml) {
        var preview = imports.preview(SUBJECT, yaml);
        assertThat(imports.apply(SUBJECT, yaml, preview.token(), List.of("metric:stations_total")).items())
            .containsExactly("metric:stations_total");
    }

    private int hits(String term) {
        return search.search(SUBJECT, term, Set.of(SemanticEntityType.METRIC), 10).size();
    }
}
