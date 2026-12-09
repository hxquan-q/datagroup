package com.dati;

import com.dati.auth.authentication.User;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.semantic.domain.SemanticEntityType;
import com.dati.semantic.domain.service.DbtImportService;
import com.dati.semantic.repository.dao.MetricDAO;
import com.dati.semantic.search.SemanticSearchEngine;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doAnswer;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:dbt-create-conflict;MODE=MySQL;DB_CLOSE_DELAY=-1")
@ActiveProfiles("test")
class DbtMetricCreateConflictTest {
    private static final String SUBJECT = "fixture-subject";
    private static final String YAML = """
        semantic_models:
          - name: inspections
            model: factory.inspections
            measures:
              - {name: inspection_count, agg: count, expr: 1}
        metrics:
          - {name: inspections_total, type: simple, type_params: {measure: inspection_count}}
          - {name: inspections_conflict, type: simple, type_params: {measure: inspection_count}}
        """;

    @Autowired private DbtImportService imports;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PlatformTransactionManager transactions;
    @Autowired private SemanticSearchEngine search;
    @MockitoSpyBean private MetricDAO metrics;

    @Test
    void databaseCodeRaceReturnsConflictAndRollsBackEarlierSelectedMetric() {
        jdbc.update("""
            insert into subject (id, datasource_id, name, created_by, created_at, updated_at)
            values ('fixture-subject', 'fixture-source', 'Inspection', 'fixture-user', current_timestamp, current_timestamp)
            """);
        jdbc.update("""
            insert into table_info (id, data_source_id, table_schema, name, created_at, updated_at)
            values ('fixture-table', 'fixture-source', 'factory', 'inspections', current_timestamp, current_timestamp)
            """);
        jdbc.update("""
            insert into subject_table (id, subject_id, table_id, created_at, updated_at)
            values ('fixture-link', 'fixture-subject', 'fixture-table', current_timestamp, current_timestamp)
            """);

        var user = new User();
        user.setId("fixture-user");
        user.setName("fixture-user");
        RequestContext.setUser(user);
        try {
            var preview = imports.preview(SUBJECT, YAML);
            assertThat(preview.items()).filteredOn(item -> item.status() == DbtImportService.Status.NEW).hasSize(2);
            var otherWriter = new TransactionTemplate(transactions);
            otherWriter.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            doAnswer(invocation -> {
                assertThat(metricNames()).containsExactly("inspections_total");
                otherWriter.executeWithoutResult(ignored -> jdbc.update("""
                    insert into metric (id, subject_id, datasource_id, code, name, sql_template,
                        max_rows, revision, timeout, created_at, updated_at)
                    values ('other-metric', 'fixture-subject', 'fixture-source', 'inspections_conflict',
                        'Concurrent manual metric', 'SELECT 1', 10, 1, 30, current_timestamp, current_timestamp)
                    """));
                return Optional.empty();
            }).when(metrics).findBySubjectIdAndCode(SUBJECT, "inspections_conflict");

            assertThatThrownBy(() -> imports.apply(SUBJECT, YAML, preview.token(),
                List.of("metric:inspections_total", "metric:inspections_conflict")))
                .isInstanceOfSatisfying(DatiException.class, error -> {
                    assertThat(error.getCode()).isEqualTo(ErrorCode.SM_METRIC_CODE_EXISTS);
                    assertThat(error).hasMessageContaining("inspections_conflict");
                });
            assertThat(metricNames()).containsExactly("Concurrent manual metric");
            assertThat(search.search(SUBJECT, "inspections_total", Set.of(SemanticEntityType.METRIC), 10)).isEmpty();
        } finally {
            RequestContext.clear();
        }
    }

    private List<String> metricNames() {
        return jdbc.queryForList("select name from metric where subject_id = ? order by code", String.class, SUBJECT);
    }
}
