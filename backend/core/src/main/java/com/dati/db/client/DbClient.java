package com.dati.db.client;

import com.dati.db.Column;
import com.dati.db.DbType;
import com.dati.db.ForeignKey;
import com.dati.db.HikariPoolManager;
import com.dati.db.JdbcConnector;
import com.dati.db.Table;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;

public interface DbClient {
    DbType getDbType();

    List<String> getSchemas(JdbcConnector jdbcConnector) throws SQLException;

    List<Table> getTables(JdbcConnector jdbcConnector, String schema) throws SQLException;

    List<Column> getColumns(JdbcConnector jdbcConnector, String schema, String table) throws SQLException;

    /** 使用已有连接查询列信息，由调用方管理连接生命周期。 */
    List<Column> getColumns(Connection connection, String schema, String table) throws SQLException;

    /**
     * Column names of every table in {@code schema}, keyed by table name and in column order, read with one
     * metadata query whatever the number of tables.
     */
    Map<String, List<String>> getColumnNames(Connection connection, String schema) throws SQLException;

    List<ForeignKey> getImportedKeys(JdbcConnector jdbcConnector, String schema, String table) throws SQLException;

    List<ForeignKey> getImportedKeys(Connection connection, String schema, String table) throws SQLException;

    String getCurrentSchema(Connection connection) throws SQLException;

    /** Opens a pooled connection and resolves the current schema for callers that only hold a connector. */
    default String getCurrentSchema(JdbcConnector jdbcConnector) throws SQLException {
        try (Connection connection = HikariPoolManager.getConnection(jdbcConnector)) {
            return getCurrentSchema(connection);
        }
    }
}
