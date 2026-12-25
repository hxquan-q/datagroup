package com.dati;

import com.dati.auth.authentication.User;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.datasource.domain.service.TableService;
import com.dati.mcp.domain.service.McpServicePublishService;
import com.dati.semantic.domain.model.Metric;
import com.dati.semantic.domain.model.MetricDimension;
import com.dati.semantic.domain.service.MetricService;
import com.dati.semantic.domain.service.SubjectPublishGate;
import jakarta.persistence.EntityManager;
import com.dati.semantic.search.SemanticSearchEngine;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import com.dati.semantic.search.EmbeddedSemanticSearchEngine;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("test")
class DatiApplicationTests {

    @Autowired private ApplicationContext context;

    @Test
    void contextLoads() {
        assertThat(context.getBean(SemanticSearchEngine.class)).isInstanceOf(EmbeddedSemanticSearchEngine.class);
        assertThat(context.getBeansOfType(ElasticsearchOperations.class)).isEmpty();
    }

    @Test
    void migratesFreshMetadataFromV1() {
        JdbcTemplate jdbc = context.getBean(JdbcTemplate.class);
        assertThat(jdbc.queryForList("""
                select "version" from "flyway_schema_history"
                where "success" = true and "version" is not null order by "installed_rank"
                """, String.class))
                .containsExactly("1", "2", "3", "4", "5", "6", "7", "8", "9", "11", "12", "13", "14", "15", "16", "17", "18", "19");
        assertThat(jdbc.queryForObject("select count(*) from mcp_audit_log", Long.class)).isNotNegative();
        assertThat(jdbc.queryForObject("select count(arguments) + count(error_message) from mcp_audit_log", Long.class))
                .isNotNegative();
        assertThat(jdbc.queryForObject("select count(transcript) from playground_session", Long.class)).isZero();
    }

    @Test
    @Transactional
    void deletingConceptClearsOwnershipAndLogicalRelationsButKeepsPhysicalJoin() {
        JdbcTemplate jdbc = context.getBean(JdbcTemplate.class);
        createOntologyFixture(jdbc);

        assertThat(jdbc.update("delete from semantic_concept where id = 'order'")).isOne();

        assertThat(jdbc.queryForObject("select concept_id from metric where id = 'order-count'",
            String.class)).isNull();
        assertThat(jdbc.queryForObject("select count(*) from semantic_concept_relation where id = 'order-item'",
            Long.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from table_relation where id = 'orders-items'",
            Long.class)).isOne();
        assertThat(jdbc.queryForObject("select count(*) from semantic_concept where id = 'item'",
            Long.class)).isOne();
    }

    @Test
    @Transactional
    void deletingImportedTableCleansUpSubjectLinksAndTheirOntology() {
        JdbcTemplate jdbc = context.getBean(JdbcTemplate.class);
        createOntologyFixture(jdbc);
        jdbc.update("""
            insert into table_info (id, data_source_id, name, created_at, updated_at)
            values ('orders', 'source', 'orders', current_timestamp, current_timestamp),
                   ('items', 'source', 'items', current_timestamp, current_timestamp)
            """);

        context.getBean(TableService.class).deleteTables(List.of("orders"));

        assertThat(jdbc.queryForList("select id from table_info where data_source_id = 'source'",
            String.class)).containsExactly("items");
        assertThat(jdbc.queryForList("select id from subject_table where subject_id = 'ontology'",
            String.class)).containsExactly("items-link");
        assertThat(jdbc.queryForList("select id from semantic_concept where subject_id = 'ontology'",
            String.class)).containsExactly("item");
        assertThat(jdbc.queryForObject("select concept_id from metric where id = 'order-count'",
            String.class)).isNull();
        assertThat(jdbc.queryForObject("select count(*) from semantic_concept_relation where id = 'order-item'",
            Long.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from table_relation where id = 'orders-items'",
            Long.class)).isZero();
    }

    @Test
    @Transactional
    void losingAnImportedTimeColumnBlocksReleaseWithoutReplacingActiveSnapshot() {
        JdbcTemplate jdbc = context.getBean(JdbcTemplate.class);
        jdbc.update("""
            insert into subject (id, datasource_id, name, created_by, created_at, updated_at)
            values ('release-subject', 'release-source', 'Assembly quality', 'release-user', current_timestamp, current_timestamp)
            """);
        jdbc.update("""
            insert into table_info (id, data_source_id, table_schema, name, created_at, updated_at)
            values ('release-table', 'release-source', 'production', 'station_event', current_timestamp, current_timestamp)
            """);
        jdbc.update("""
            insert into subject_table (id, subject_id, table_id, created_at, updated_at)
            values ('release-link', 'release-subject', 'release-table', current_timestamp, current_timestamp)
            """);
        jdbc.update("""
            insert into column_info (id, table_id, name, column_type, created_at, updated_at)
            values ('release-column', 'release-table', 'occurred_at', 'TIMESTAMP', current_timestamp, current_timestamp)
            """);
        jdbc.update("""
            insert into metric (id, subject_id, datasource_id, code, name, fact_schema, fact_table_name, time_field,
                measure_expression, max_rows, revision, timeout, created_at, updated_at)
            values ('release-metric', 'release-subject', 'release-source', 'stations', 'Station count', 'production',
                'station_event', 'occurred_at', 'COUNT(*)', 10, 1, 30, current_timestamp, current_timestamp)
            """);
        jdbc.update("""
            insert into mcp_service (id, code, name, status, created_by, created_at, updated_at)
            values ('release-service', 'release-service', 'Quality service', 'DRAFT', 'release-user',
                current_timestamp, current_timestamp)
            """);
        jdbc.update("""
            insert into mcp_service_data_scope (id, service_id, scope_type, reference_id, created_at, updated_at)
            values ('release-scope', 'release-service', 'SUBJECT', 'release-subject', current_timestamp, current_timestamp)
            """);
        var user = new User();
        user.setId("release-user");
        user.setName("release-user");
        RequestContext.setUser(user);
        try {
            var publisher = context.getBean(McpServicePublishService.class);
            var report = context.getBean(SubjectPublishGate.class);
            var release = publisher.publish("release-service", "Known good schema");
            assertThat(release.getVersionNumber()).isEqualTo(1);
            assertThat(release.getContent().getMetrics().getFirst().timeField()).isEqualTo("occurred_at");
            context.getBean(EntityManager.class).flush();
            jdbc.update("delete from column_info where id = 'release-column'");
            assertThat(report.preflight("release-subject").blockers()).extracting(SubjectPublishGate.Issue::code)
                .containsExactly("METRIC_COLUMN_MISSING");
            assertThatThrownBy(() -> publisher.publish("release-service", "Column unavailable"))
                .isInstanceOfSatisfying(DatiException.class,
                    error -> assertThat(error.getCode()).isEqualTo(ErrorCode.MS_SERVICE_VALIDATION_FAILED));
            assertThat(jdbc.queryForObject("select active_version_number from mcp_service where id = 'release-service'",
                Integer.class)).isEqualTo(1);
            assertThat(jdbc.queryForObject("select count(*) from mcp_service_snapshot where service_id = 'release-service'",
                Integer.class)).isEqualTo(1);
        } finally {
            RequestContext.clear();
        }
    }

    @Test
    @Transactional
    void changingRequiredPermissionJoinToFanOutBlocksRepublish() {
        JdbcTemplate jdbc = context.getBean(JdbcTemplate.class);
        jdbc.update("""
            insert into subject (id, datasource_id, name, created_by, created_at, updated_at)
            values ('perm-subject', 'perm-source', 'Station checks', 'perm-user', current_timestamp, current_timestamp)
            """);
        jdbc.update("""
            insert into table_info (id, data_source_id, table_schema, name, created_at, updated_at)
            values ('perm-fact', 'perm-source', 'factory', 'inspections', current_timestamp, current_timestamp),
                   ('perm-dim', 'perm-source', 'factory', 'stations', current_timestamp, current_timestamp)
            """);
        jdbc.update("""
            insert into subject_table (id, subject_id, table_id, created_at, updated_at)
            values ('perm-fact-link', 'perm-subject', 'perm-fact', current_timestamp, current_timestamp),
                   ('perm-dim-link', 'perm-subject', 'perm-dim', current_timestamp, current_timestamp)
            """);
        jdbc.update("""
            insert into column_info (id, table_id, name, column_type, created_at, updated_at)
            values ('perm-column-1', 'perm-fact', 'station_id', 'INTEGER', current_timestamp, current_timestamp),
                   ('perm-column-2', 'perm-dim', 'id', 'INTEGER', current_timestamp, current_timestamp),
                   ('perm-column-3', 'perm-dim', 'plant_code', 'VARCHAR', current_timestamp, current_timestamp)
            """);
        jdbc.update("""
            insert into table_relation (id, subject_id, fact_table_id, dimension_table_id, fact_column,
                dimension_column, cardinality, revision, created_at, updated_at)
            values ('perm-join', 'perm-subject', 'perm-fact', 'perm-dim', 'station_id', 'id',
                'MANY_TO_ONE', 1, current_timestamp, current_timestamp)
            """);
        jdbc.update("""
            insert into mcp_service (id, code, name, status, created_by, created_at, updated_at)
            values ('perm-service', 'perm-service', 'Station metrics', 'DRAFT', 'perm-user', current_timestamp, current_timestamp)
            """);
        jdbc.update("""
            insert into mcp_service_data_scope (id, service_id, scope_type, reference_id, created_at, updated_at)
            values ('perm-scope', 'perm-service', 'SUBJECT', 'perm-subject', current_timestamp, current_timestamp)
            """);
        var user = new User();
        user.setId("perm-user");
        user.setName("perm-user");
        RequestContext.setUser(user);
        try {
            var permission = new MetricDimension();
            permission.setName("plant");
            permission.setTableName("stations");
            permission.setColumn("plant_code");
            var metric = new Metric();
            metric.setName("Complete inspections");
            metric.setCode("complete_inspections");
            metric.setFactSchema("factory");
            metric.setFactTableName("inspections");
            metric.setMeasureExpression("COUNT(*)");
            metric.setPermissionDimension("plant");
            metric.setDimensionMappings(List.of(permission));
            var drafted = context.getBean(MetricService.class).createMetric("perm-subject", metric);
            var publisher = context.getBean(McpServicePublishService.class);
            var gate = context.getBean(SubjectPublishGate.class);
            var release = publisher.publish("perm-service", "Approved join");
            assertThat(release.getVersionNumber()).isEqualTo(1);
            var persistence = context.getBean(EntityManager.class);
            persistence.flush();
            jdbc.update("update table_relation set cardinality = 'ONE_TO_MANY', revision = 2 where id = 'perm-join'");
            persistence.clear();

            assertThat(gate.preflight("perm-subject").blockers()).singleElement()
                .satisfies(issue -> {
                    assertThat(issue.code()).isEqualTo("METRIC_PERMISSION_BINDING_INVALID");
                    assertThat(issue.resourceId()).isEqualTo(drafted.getId());
                });
            assertThatThrownBy(() -> publisher.publish("perm-service", "Fan-out join"))
                .isInstanceOfSatisfying(DatiException.class, error ->
                    assertThat(error.getCode()).isEqualTo(ErrorCode.MS_SERVICE_VALIDATION_FAILED));
            assertThat(jdbc.queryForObject("select active_version_number from mcp_service where id = 'perm-service'",
                Integer.class)).isEqualTo(1);
            assertThat(jdbc.queryForObject("select count(*) from mcp_service_snapshot where service_id = 'perm-service'",
                Integer.class)).isOne();
        } finally {
            RequestContext.clear();
        }
    }

    private static void createOntologyFixture(JdbcTemplate jdbc) {
        jdbc.update("""
            insert into subject_table (id, subject_id, table_id, created_at, updated_at)
            values ('orders-link', 'ontology', 'orders', current_timestamp, current_timestamp),
                   ('items-link', 'ontology', 'items', current_timestamp, current_timestamp)
            """);
        jdbc.update("""
            insert into semantic_concept (id, subject_id, code, name, definition, synonyms,
                subject_table_id, primary_key_column)
            values ('order', 'ontology', 'orders', 'Order', 'Orders', '[]', 'orders-link', 'id'),
                   ('item', 'ontology', 'items', 'Item', 'Items', '[]', 'items-link', 'id')
            """);
        jdbc.update("""
            insert into table_relation (id, subject_id, fact_table_id, dimension_table_id, fact_column,
                dimension_column, cardinality, revision, created_at, updated_at)
            values ('orders-items', 'ontology', 'orders', 'items', 'item_id', 'id', 'MANY_TO_ONE',
                1, current_timestamp, current_timestamp)
            """);
        jdbc.update("""
            insert into semantic_concept_relation (id, subject_id, from_concept_id, to_concept_id,
                name, definition, cardinality, table_relation_id)
            values ('order-item', 'ontology', 'order', 'item', 'Contains', 'Contains an item',
                'MANY_TO_ONE', 'orders-items')
            """);
        jdbc.update("""
            insert into metric (id, subject_id, datasource_id, code, concept_id, max_rows, revision,
                timeout, created_at, updated_at)
            values ('order-count', 'ontology', 'source', 'order_count', 'order', 10, 1, 30,
                current_timestamp, current_timestamp)
            """);

    }

}
