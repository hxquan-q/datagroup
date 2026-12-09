package com.dati;

import com.dati.auth.authentication.User;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.mcp.domain.service.McpServicePublishService;
import com.dati.mcp.domain.service.McpTableRelationSnapshotService;
import com.dati.semantic.domain.model.Metric;
import com.dati.semantic.domain.model.MetricDimension;
import com.dati.semantic.domain.service.MetricService;
import com.dati.semantic.domain.service.SubjectPublishGate;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doCallRealMethod;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:frozen-permission;MODE=MySQL;DB_CLOSE_DELAY=-1")
@ActiveProfiles("test")
class FrozenPermissionBindingTest {
    private static final String SUBJECT = "freeze-subject";
    private static final String SERVICE = "freeze-service";

    @Autowired private JdbcTemplate jdbc;
    @Autowired private PlatformTransactionManager transactions;
    @Autowired private McpServicePublishService publisher;
    @Autowired private MetricService metrics;
    @Autowired private SubjectPublishGate gate;
    @MockitoSpyBean private McpTableRelationSnapshotService relationSnapshots;

    @Test
    void rejectsTheCandidateWhenARequiredPermissionJoinDisappearsAfterPreflight() {
        createFixture();
        var user = new User();
        user.setId("freeze-user");
        user.setName("freeze-user");
        RequestContext.setUser(user);
        try {
            var dimension = new MetricDimension();
            dimension.setName("plant");
            dimension.setTableName("stations");
            dimension.setColumn("plant_code");
            var metric = new Metric();
            metric.setName("Inspections");
            metric.setCode("inspection_count");
            metric.setFactSchema("factory");
            metric.setFactTableName("inspections");
            metric.setMeasureExpression("COUNT(*)");
            metric.setPermissionDimension("plant");
            metric.setDimensionMappings(List.of(dimension));
            var drafted = metrics.createMetric(SUBJECT, metric);

            var active = publisher.publish(SERVICE, "Original release");
            assertThat(active.getContent().getRelations()).hasSize(1);
            assertThat(gate.preflight(SUBJECT).blockers()).isEmpty();

            var concurrentCatalogEdit = new TransactionTemplate(transactions);
            concurrentCatalogEdit.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            doAnswer(invocation -> {
                concurrentCatalogEdit.executeWithoutResult(ignored ->
                    assertThat(jdbc.update("delete from table_relation where id = 'freeze-join'")).isOne());
                return invocation.callRealMethod();
            }).when(relationSnapshots).buildRelationDrafts(eq(List.of(SUBJECT)), anyList());

            assertThatThrownBy(() -> publisher.publish(SERVICE, "Candidate with vanished join"))
                .isInstanceOfSatisfying(DatiException.class, error -> {
                    assertThat(error.getCode()).isEqualTo(ErrorCode.MS_SERVICE_VALIDATION_FAILED);
                    assertThat(error).hasMessageContaining("plant");
                });
            assertThat(jdbc.queryForObject("select active_version_id from mcp_service where id = ?", String.class, SERVICE))
                .isEqualTo(active.getId());
            var persisted = publisher.getSnapshots(SERVICE);
            assertThat(persisted).singleElement().satisfies(snapshot -> {
                assertThat(snapshot.getVersionNumber()).isEqualTo(1);
                assertThat(snapshot.getContent().getRelations()).hasSize(1);
            });

            doCallRealMethod().when(relationSnapshots).buildRelationDrafts(eq(List.of(SUBJECT)), anyList());
            var optionalDimensionDraft = new Metric();
            optionalDimensionDraft.setPermissionDimension("");
            optionalDimensionDraft.setAllowedDimensions(List.of("plant"));
            optionalDimensionDraft.setDimensionMappings(List.of(dimension));
            metrics.updateMetric(drafted.getId(), optionalDimensionDraft);
            var optional = publisher.publish(SERVICE, "Dimension is now optional");
            assertThat(optional.getVersionNumber()).isEqualTo(2);
            assertThat(optional.getContent().getRelations()).isEmpty();
            assertThat(optional.getContent().getMetrics()).singleElement()
                .satisfies(published -> assertThat(published.allowedDimensions()).containsExactly("plant"));
        } finally {
            RequestContext.clear();
        }
    }

    private void createFixture() {
        jdbc.update("""
            insert into subject (id, datasource_id, name, created_by, created_at, updated_at)
            values ('freeze-subject', 'freeze-source', 'Station checks', 'freeze-user', current_timestamp, current_timestamp)
            """);
        jdbc.update("""
            insert into table_info (id, data_source_id, table_schema, name, created_at, updated_at)
            values ('freeze-fact', 'freeze-source', 'factory', 'inspections', current_timestamp, current_timestamp),
                   ('freeze-dim', 'freeze-source', 'factory', 'stations', current_timestamp, current_timestamp)
            """);
        jdbc.update("""
            insert into subject_table (id, subject_id, table_id, created_at, updated_at)
            values ('freeze-fact-link', 'freeze-subject', 'freeze-fact', current_timestamp, current_timestamp),
                   ('freeze-dim-link', 'freeze-subject', 'freeze-dim', current_timestamp, current_timestamp)
            """);
        jdbc.update("""
            insert into column_info (id, table_id, name, column_type, created_at, updated_at)
            values ('freeze-col-1', 'freeze-fact', 'station_id', 'INTEGER', current_timestamp, current_timestamp),
                   ('freeze-col-2', 'freeze-dim', 'id', 'INTEGER', current_timestamp, current_timestamp),
                   ('freeze-col-3', 'freeze-dim', 'plant_code', 'VARCHAR', current_timestamp, current_timestamp)
            """);
        jdbc.update("""
            insert into table_relation (id, subject_id, fact_table_id, dimension_table_id, fact_column,
                dimension_column, cardinality, revision, created_at, updated_at)
            values ('freeze-join', 'freeze-subject', 'freeze-fact', 'freeze-dim', 'station_id', 'id',
                'MANY_TO_ONE', 1, current_timestamp, current_timestamp)
            """);
        jdbc.update("""
            insert into mcp_service (id, code, name, status, created_by, created_at, updated_at)
            values ('freeze-service', 'freeze-service', 'Station metrics', 'DRAFT', 'freeze-user', current_timestamp, current_timestamp)
            """);
        jdbc.update("""
            insert into mcp_service_data_scope (id, service_id, scope_type, reference_id, created_at, updated_at)
            values ('freeze-scope', 'freeze-service', 'SUBJECT', 'freeze-subject', current_timestamp, current_timestamp)
            """);
    }
}
