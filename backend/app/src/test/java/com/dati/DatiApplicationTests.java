package com.dati;

import com.dati.datasource.domain.service.TableService;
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
                .containsExactly("1", "2", "3", "4", "5", "6", "7", "8");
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
