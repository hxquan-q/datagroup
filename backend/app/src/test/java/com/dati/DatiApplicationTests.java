package com.dati;

import com.dati.semantic.search.SemanticSearchEngine;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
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
    void migratesTheMetadataBaselineAndAuditTable() {
        JdbcTemplate jdbc = context.getBean(JdbcTemplate.class);
        assertThat(jdbc.queryForList("select \"version\" from \"flyway_schema_history\" where \"success\" = true order by \"installed_rank\"", String.class))
                .contains("1", "2", "3");
        assertThat(jdbc.queryForObject("select count(*) from mcp_audit_log", Long.class)).isNotNegative();
    }

    @Test
    void baselinesALegacySchemaWithAMissingPlaygroundTable() {
        var source = new DriverManagerDataSource("jdbc:h2:mem:legacy-playground;DB_CLOSE_DELAY=-1", "sa", "");
        var jdbc = new JdbcTemplate(source);
        jdbc.execute("create table existing_data (id integer primary key)");
        jdbc.update("insert into existing_data values (1)");

        var flyway = Flyway.configure().dataSource(source)
            .locations("classpath:db/migration/h2", "classpath:db/migration/common")
            .baselineOnMigrate(true).baselineVersion("1").load();
        flyway.migrate();

        assertThat(jdbc.queryForObject("select id from existing_data", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(transcript) from playground_session", Long.class)).isZero();
        assertThat(flyway.info().current().getVersion().getVersion()).isEqualTo("3");
    }

}
