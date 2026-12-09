package com.dati;

import com.dati.auth.authentication.User;
import com.dati.base.RequestContext;
import com.dati.datasource.domain.service.ColumnValueService;
import com.dati.db.HikariPoolManager;
import com.dati.db.JdbcConnector;
import com.dati.semantic.domain.SemanticEntityType;
import com.dati.semantic.search.SemanticSearchEngine;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.sql.DriverManager;
import java.sql.SQLException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:column-value-meta;MODE=MySQL;DB_CLOSE_DELAY=-1")
@ActiveProfiles("test")
class ColumnValueSchemaTest {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ColumnValueService values;
    @Autowired private SemanticSearchEngine index;
    @Autowired private TransactionTemplate transactions;

    @Test
    void refreshesOnlyValuesFromTheGovernedSchema() throws Exception {
        String url = "jdbc:h2:mem:column-value-source;DATABASE_TO_LOWER=TRUE";
        var user = new User();
        user.setId("owner");
        user.setName("owner");
        RequestContext.setUser(user);
        try (var connection = DriverManager.getConnection(url, "sa", ""); var sql = connection.createStatement()) {
            sql.execute("create schema factory");
            sql.execute("create table public.orders (\"Order Status\" varchar(64))");
            sql.execute("create table factory.orders (\"Order Status\" varchar(64))");
            sql.execute("insert into public.orders values ('default-only')");
            sql.execute("insert into factory.orders values ('initial')");
            jdbc.update("""
                insert into data_source (id,name,jdbc_url,type,user_name,created_by,created_at,updated_at)
                values ('src','Source',?,'UNKNOWN','sa','owner',current_timestamp,current_timestamp)
                """, url);
            jdbc.update("""
                insert into table_info (id,data_source_id,table_schema,name,created_at,updated_at)
                values ('table','src','factory','orders',current_timestamp,current_timestamp)
                """);
            jdbc.update("""
                insert into column_info (id,table_id,name,created_at,updated_at)
                values ('field','table','Order Status',current_timestamp,current_timestamp)
                """);
            values.extractValues("src", "table", "field", false);
            assertIndexedValues("initial");
            sql.execute("update factory.orders set \"Order Status\" = 'current'");
            transactions.executeWithoutResult(tx -> {
                try {
                    values.extractValues("src", "table", "field", true);
                } catch (SQLException e) {
                    throw new AssertionError(e);
                }
                tx.setRollbackOnly();
            });
            assertIndexedValues("initial");
            var independent = new TransactionTemplate(transactions.getTransactionManager());
            independent.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            transactions.executeWithoutResult(tx -> {
                extract();
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        try {
                            sql.execute("update factory.orders set \"Order Status\" = 'latest'");
                        } catch (SQLException e) {
                            throw new AssertionError(e);
                        }
                        independent.executeWithoutResult(next -> extract());
                    }
                });
            });
            assertIndexedValues("latest");
            sql.execute("drop table factory.orders");
            assertThatThrownBy(() -> values.extractValues("src", "table", "field", true)).isInstanceOf(SQLException.class);
            assertIndexedValues("latest");
            jdbc.update("update table_info set table_schema = null where id = 'table'");
            values.extractValues("src", "table", "field", true);
            assertIndexedValues("default-only");
        } finally {
            HikariPoolManager.close(new JdbcConnector(url, "sa", null));
            RequestContext.clear();
        }
    }

    private void extract() {
        try {
            values.extractValues("src", "table", "field", true);
        } catch (SQLException e) {
            throw new AssertionError(e);
        }
    }

    private void assertIndexedValues(String expected) {
        assertThat(jdbc.queryForList("select value_text from column_value where column_id='field'", String.class))
            .containsExactly(expected);
        assertThat(index.findByTableFieldAndType("table", "Order Status", SemanticEntityType.FIELD_VALUE))
            .singleElement().satisfies(doc -> assertThat(doc.getKeywords()).contains(expected));
    }
}
