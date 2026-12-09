package com.dati;

import com.dati.auth.authentication.User;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.datasource.domain.service.ColumnService;
import com.dati.datasource.domain.service.JdbcMetaService;
import com.dati.db.Column;
import com.dati.mcp.domain.service.McpServicePublishService;
import com.dati.mcp.domain.service.McpToolService;
import com.dati.semantic.domain.model.Metric;
import com.dati.semantic.domain.model.MetricDimension;
import com.dati.semantic.domain.service.MetricService;
import com.dati.semantic.domain.service.SubjectPublishGate;
import com.dati.semantic.domain.service.SubjectService;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:frozen-catalog;MODE=MySQL;DB_CLOSE_DELAY=-1")
@ActiveProfiles("test")
class FrozenPermissionCatalogTest {
    private static final String OWNER = "catalog-owner";
    private static final String SCHEMA = "factory";
    private static final String FACT = "inspections";
    private enum CatalogEdit { REMOVE_COLUMN, UNLINK_TABLE, REMOVE_OPTIONAL_COLUMN }

    @Autowired private JdbcTemplate jdbc;
    @Autowired private PlatformTransactionManager transactions;
    @Autowired private McpServicePublishService publisher;
    @Autowired private MetricService metrics;
    @Autowired private SubjectPublishGate gate;
    @Autowired private SubjectService subjects;
    @Autowired private ColumnService columns;
    @MockitoSpyBean private JdbcMetaService sourceMetadata;
    @MockitoSpyBean private McpToolService tools;

    @ParameterizedTest
    @EnumSource(CatalogEdit.class)
    void rechecksOnlyMandatoryPermissionBindingsAfterTheCatalogChanges(CatalogEdit edit) throws Exception {
        String key = Integer.toString(edit.ordinal());
        String subject = "catalog-subject-" + key;
        String service = "catalog-service-" + key;
        String source = "catalog-source-" + key;
        String table = "catalog-table-" + key;
        createFixture(subject, service, source, table);
        var user = new User();
        user.setId(OWNER);
        user.setName(OWNER);
        RequestContext.setUser(user);
        try {
            var dimension = new MetricDimension();
            dimension.setName("plant");
            dimension.setTableName(FACT);
            dimension.setColumn("plant_code");
            var metric = new Metric();
            metric.setName("Inspections");
            metric.setCode("inspection_count");
            metric.setFactSchema(SCHEMA);
            metric.setFactTableName(FACT);
            metric.setMeasureExpression("COUNT(*)");
            metric.setDimensionMappings(List.of(dimension));
            metric.setAllowedDimensions(List.of("plant"));
            var required = edit != CatalogEdit.REMOVE_OPTIONAL_COLUMN;
            if (required) metric.setPermissionDimension("plant");
            metrics.createMetric(subject, metric);

            var active = publisher.publish(service, "Original release");
            assertThat(active.getContent().getDataScopes()).singleElement()
                .satisfies(scope -> assertThat(scope.resolvedTables()).singleElement()
                    .satisfies(resolved -> assertThat(resolved.tableName()).isEqualTo(FACT)));
            assertThat(gate.preflight(subject).blockers()).isEmpty();

            doReturn(List.of(new Column("station_id", "INTEGER", null, false, false)))
                .when(sourceMetadata).getColumns(source, SCHEMA, FACT);
            doReturn(List.of()).when(sourceMetadata).getImportedKeys(source, SCHEMA, FACT);
            var catalogEdit = new TransactionTemplate(transactions);
            catalogEdit.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            doAnswer(invocation -> {
                catalogEdit.executeWithoutResult(ignored -> {
                    if (edit == CatalogEdit.UNLINK_TABLE) {
                        subjects.removeTableFromSubject(subject, table);
                    } else {
                        refreshColumns(source, table);
                    }
                });
                return invocation.callRealMethod();
            }).doCallRealMethod().when(tools).listTools(service);

            if (required) {
                assertThatThrownBy(() -> publisher.publish(service, "Candidate after a catalog change"))
                    .isInstanceOfSatisfying(DatiException.class, error -> {
                        assertThat(error.getCode()).isEqualTo(ErrorCode.MS_SERVICE_VALIDATION_FAILED);
                        assertThat(error).hasMessageContaining("plant");
                    });
                assertThat(jdbc.queryForObject("select active_version_id from mcp_service where id = ?", String.class, service))
                    .isEqualTo(active.getId());
                assertThat(publisher.getSnapshots(service)).extracting(snapshot -> snapshot.getVersionNumber())
                    .containsExactly(1);
            } else {
                var published = publisher.publish(service, "Optional dimension");
                assertThat(published.getVersionNumber()).isEqualTo(2);
                assertThat(published.getContent().getMetrics()).singleElement()
                    .satisfies(draft -> assertThat(draft.allowedDimensions()).containsExactly("plant"));
            }
            String check = edit == CatalogEdit.UNLINK_TABLE
                ? "select count(*) from subject_table where table_id = ?"
                : "select count(*) from column_info where table_id = ? and name = 'plant_code'";
            assertThat(jdbc.queryForObject(check, Integer.class, table)).isZero();
        } finally {
            RequestContext.clear();
        }
    }

    private void refreshColumns(String source, String table) {
        try {
            assertThat(columns.syncColumnsSystem(source, table, false)).isEmpty();
        } catch (java.sql.SQLException e) {
            throw new AssertionError("Catalog refresh failed", e);
        }
    }

    private void createFixture(String subject, String service, String source, String table) {
        jdbc.update("""
            insert into subject (id, datasource_id, name, created_by, created_at, updated_at)
            values (?, ?, 'Station checks', ?, current_timestamp, current_timestamp)
            """, subject, source, OWNER);
        jdbc.update("""
            insert into table_info (id, data_source_id, table_schema, name, created_at, updated_at)
            values (?, ?, ?, ?, current_timestamp, current_timestamp)
            """, table, source, SCHEMA, FACT);
        jdbc.update("""
            insert into subject_table (id, subject_id, table_id, created_at, updated_at)
            values (?, ?, ?, current_timestamp, current_timestamp)
            """, table + "-link", subject, table);
        jdbc.update("""
            insert into column_info (id, table_id, name, column_type, created_at, updated_at)
            values (?, ?, 'station_id', 'INTEGER', current_timestamp, current_timestamp),
                   (?, ?, 'plant_code', 'VARCHAR', current_timestamp, current_timestamp)
            """, table + "-station", table, table + "-plant", table);
        jdbc.update("""
            insert into mcp_service (id, code, name, status, created_by, created_at, updated_at)
            values (?, ?, 'Station metrics', 'DRAFT', ?, current_timestamp, current_timestamp)
            """, service, service, OWNER);
        jdbc.update("""
            insert into mcp_service_data_scope (id, service_id, scope_type, reference_id, created_at, updated_at)
            values (?, ?, 'SUBJECT', ?, current_timestamp, current_timestamp)
            """, service + "-scope", service, subject);
    }
}
