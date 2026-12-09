package com.dati.db.client;

import com.dati.db.Column;
import java.sql.DriverManager;
import org.junit.jupiter.api.Test;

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
}
