package com.dati;

import com.dati.semantic.search.SemanticSearchEngine;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.jdbc.core.JdbcTemplate;
import com.dati.semantic.search.EmbeddedSemanticSearchEngine;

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
                .containsExactly("1", "2", "3", "4", "5");
        assertThat(jdbc.queryForObject("select count(*) from mcp_audit_log", Long.class)).isNotNegative();
        assertThat(jdbc.queryForObject("select count(transcript) from playground_session", Long.class)).isZero();
    }

}
