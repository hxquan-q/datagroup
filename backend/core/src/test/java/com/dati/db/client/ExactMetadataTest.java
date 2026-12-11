package com.dati.db.client;

import com.dati.db.Column;
import java.sql.DriverManager;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import static org.assertj.core.api.Assertions.assertThat;

class ExactMetadataTest {
    @Test
    void resolvesLiteralSchemaAndTableNamesBeforeAssigningKeys() throws Exception {
        try (var conn = DriverManager.getConnection("jdbc:h2:mem:exact_metadata");
             var sql = conn.createStatement()) {
            sql.execute("CREATE SCHEMA RETAIL_DW");
            sql.execute("CREATE SCHEMA RETAILXDW");
            sql.execute("CREATE TABLE RETAIL_DW.ORDER_LINE (ID INT PRIMARY KEY)");
            sql.execute("CREATE TABLE RETAIL_DW.ORDERXLINE (UNRELATED INT)");
            sql.execute("CREATE TABLE RETAILXDW.ORDER_LINE (WRONG_SCHEMA INT)");
            var columns = new PostgresqlDbClient().getColumns(conn, "RETAIL_DW", "ORDER_LINE");
            assertThat(columns).extracting(Column::name).containsExactly("ID");
        }
    }

    @Test
    void readsTheColumnNamesOfEveryTableInOneLiteralSchema() throws Exception {
        try (var conn = DriverManager.getConnection("jdbc:h2:mem:schema_column_names");
             var sql = conn.createStatement()) {
            sql.execute("CREATE SCHEMA RETAIL_DW");
            sql.execute("CREATE SCHEMA RETAILXDW");
            sql.execute("CREATE TABLE RETAIL_DW.ORDER_LINE (ID INT, AMOUNT INT)");
            sql.execute("CREATE TABLE RETAIL_DW.CUSTOMER (ID INT)");
            sql.execute("CREATE TABLE RETAILXDW.ORDER_LINE (WRONG_SCHEMA INT)");
            Map<String, List<String>> expected = Map.of("ORDER_LINE", List.of("ID", "AMOUNT"),
                "CUSTOMER", List.of("ID"));
            assertThat(new PostgresqlDbClient().getColumnNames(conn, "RETAIL_DW")).isEqualTo(expected);
            assertThat(new MysqlDbClient().getColumnNames(conn, "RETAIL_DW")).isEqualTo(expected);
        }
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "DATI_TEST_POSTGRES_URL", matches = "jdbc:postgresql:.*")
    void partialUniqueIndexDoesNotMakeTheColumnUniqueForAllRows() throws Exception {
        try (var conn = DriverManager.getConnection(System.getenv("DATI_TEST_POSTGRES_URL"), "postgres",
                System.getenv("DATI_TEST_POSTGRES_PASSWORD"));
             var sql = conn.createStatement()) {
            sql.execute("CREATE TEMP TABLE accounts (id INT PRIMARY KEY, email TEXT, login TEXT UNIQUE, active BOOLEAN)");
            sql.execute("CREATE UNIQUE INDEX login_pair ON accounts(email, lower(login))");
            sql.execute("CREATE UNIQUE INDEX active_email ON accounts(email) WHERE active");
            sql.execute("INSERT INTO accounts VALUES (1,'shared','first',false),(2,'shared','second',false)");
            try (var schema = sql.executeQuery("SELECT pg_my_temp_schema()::regnamespace::text")) {
                schema.next();
                var columns = new PostgresqlDbClient().getColumns(conn, schema.getString(1), "accounts");
                assertThat(columns).filteredOn(Column::uniqueKey).extracting(Column::name)
                    .containsExactlyInAnyOrder("id", "login");
            }
        }
    }
}
