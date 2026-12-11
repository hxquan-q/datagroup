package com.dati.db.client;

import com.dati.db.Column;
import com.dati.db.ForeignKey;
import com.dati.db.HikariPoolManager;
import com.dati.db.JdbcConnector;
import com.dati.db.Table;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public abstract class AbstractDbClient implements DbClient {

    private static final String CATALOG_COLUMN = "TABLE_CAT";
    private static final String SCHEMA_COLUMN = "TABLE_SCHEM";
    private static final String TABLE_COLUMN = "TABLE_NAME";

    /**
     * Indicates whether the database uses JDBC Catalog as the user-facing Schema concept.
     * MySQL-family databases (MySQL, MariaDB, Doris) return true;
     * standard schema databases (PostgreSQL, ClickHouse, Oracle) return false (default).
     */
    protected boolean isCatalogAsSchema() {
        return false;
    }

    protected String[] discoverableTableTypes() {
        return new String[]{"TABLE", "VIEW"};
    }

    @Override
    public List<String> getSchemas(JdbcConnector jdbcConnector) throws SQLException {
        return isCatalogAsSchema() ? getCatalogs(jdbcConnector) : getStandardSchemas(jdbcConnector);
    }

    @Override
    public List<Table> getTables(JdbcConnector jdbcConnector, String schema) throws SQLException {
        String actualCatalog = isCatalogAsSchema() ? schema : null;
        String actualSchema = isCatalogAsSchema() ? null : schema;

        List<Table> tables = new ArrayList<>();
        try (Connection connection = HikariPoolManager.getConnection(jdbcConnector);
             ResultSet resultSet = connection.getMetaData().getTables(actualCatalog, literalPattern(connection, actualSchema), null, discoverableTableTypes())) {
            while (resultSet.next()) {
                String tableName = resultSet.getString(TABLE_COLUMN);
                String tableComment = resultSet.getString("REMARKS");
                tables.add(new Table(tableName, tableComment));
            }
        }
        return tables;
    }

    @Override
    public List<Column> getColumns(JdbcConnector jdbcConnector, String schema, String table) throws SQLException {
        try (Connection connection = HikariPoolManager.getConnection(jdbcConnector)) {
            return getColumns(connection, schema, table);
        }
    }

    @Override
    public List<Column> getColumns(Connection connection, String schema, String table) throws SQLException {
        String actualCatalog = isCatalogAsSchema() ? schema : null;
        String actualSchema = isCatalogAsSchema() ? null : schema;

        List<Column> columns = new ArrayList<>();
        try (ResultSet resultSet = connection.getMetaData().getColumns(actualCatalog,
                literalPattern(connection, actualSchema), literalPattern(connection, table), null)) {
            while (resultSet.next()) {
                columns.add(new Column(
                    resultSet.getString("COLUMN_NAME"),
                    resultSet.getString("TYPE_NAME"),
                    resultSet.getString("REMARKS")));
            }
        }
        Set<String> primaryKeys = primaryKeyColumns(connection, actualCatalog, actualSchema, table);
        Set<String> uniqueColumns = singleColumnUniqueIndexes(connection, actualCatalog, actualSchema, table);
        if (primaryKeys.size() == 1) uniqueColumns.addAll(primaryKeys);
        return columns.stream()
            .map(column -> new Column(column.name(), column.type(), column.comment(),
                primaryKeys.contains(column.name()), uniqueColumns.contains(column.name())))
            .toList();
    }

    /**
     * MySQL-family databases read {@code information_schema.COLUMNS}: their drivers answer a match-all table
     * pattern with one query per table. Other databases answer {@link java.sql.DatabaseMetaData#getColumns} with a
     * match-all table pattern in one query.
     */
    @Override
    public Map<String, List<String>> getColumnNames(Connection connection, String schema) throws SQLException {
        Map<String, List<String>> columns = new LinkedHashMap<>();
        if (isCatalogAsSchema()) {
            try (PreparedStatement statement = connection.prepareStatement("""
                    SELECT TABLE_NAME, COLUMN_NAME FROM information_schema.COLUMNS
                    WHERE TABLE_SCHEMA = ? ORDER BY TABLE_NAME, ORDINAL_POSITION""")) {
                statement.setString(1, schema);
                try (ResultSet rows = statement.executeQuery()) {
                    while (rows.next()) {
                        columns.computeIfAbsent(rows.getString(1), table -> new ArrayList<>()).add(rows.getString(2));
                    }
                }
            }
            return columns;
        }
        try (ResultSet rows = connection.getMetaData().getColumns(null, literalPattern(connection, schema), "%", "%")) {
            while (rows.next()) {
                columns.computeIfAbsent(rows.getString(TABLE_COLUMN), table -> new ArrayList<>())
                    .add(rows.getString("COLUMN_NAME"));
            }
        }
        return columns;
    }

    @Override
    public List<ForeignKey> getImportedKeys(JdbcConnector jdbcConnector, String schema, String table) throws SQLException {
        try (Connection connection = HikariPoolManager.getConnection(jdbcConnector)) {
            return getImportedKeys(connection, schema, table);
        }
    }

    @Override
    public List<ForeignKey> getImportedKeys(Connection connection, String schema, String table) throws SQLException {
        String actualCatalog = isCatalogAsSchema() ? schema : null;
        String actualSchema = isCatalogAsSchema() ? null : schema;
        List<ForeignKey> keys = new ArrayList<>();
        try (ResultSet rs = connection.getMetaData().getImportedKeys(actualCatalog, actualSchema, table)) {
            while (rs.next()) {
                keys.add(new ForeignKey(
                    value(rs.getString("FK_NAME")),
                    rs.getString("FKCOLUMN_NAME"),
                    referencedSchema(rs),
                    rs.getString("PKTABLE_NAME"),
                    rs.getString("PKCOLUMN_NAME"),
                    ruleName(rs.getShort("UPDATE_RULE")),
                    ruleName(rs.getShort("DELETE_RULE")),
                    rs.getShort("KEY_SEQ")));
            }
        }
        return keys;
    }

    private static String literalPattern(Connection connection, String name) throws SQLException {
        if (name == null) return null;
        String escape = connection.getMetaData().getSearchStringEscape();
        if (escape == null || escape.isEmpty()) return name;
        return name.replace(escape, escape + escape).replace("_", escape + "_").replace("%", escape + "%");
    }

    private String referencedSchema(ResultSet rs) throws SQLException {
        return isCatalogAsSchema() ? value(rs.getString("PKTABLE_CAT")) : value(rs.getString("PKTABLE_SCHEM"));
    }

    private static String value(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private static String ruleName(short rule) {
        return switch (rule) {
            case java.sql.DatabaseMetaData.importedKeyCascade -> "CASCADE";
            case java.sql.DatabaseMetaData.importedKeyRestrict -> "RESTRICT";
            case java.sql.DatabaseMetaData.importedKeySetNull -> "SET NULL";
            case java.sql.DatabaseMetaData.importedKeySetDefault -> "SET DEFAULT";
            default -> "NO ACTION";
        };
    }

    private static Set<String> primaryKeyColumns(Connection connection, String catalog, String schema, String table) throws SQLException {
        Set<String> result = new HashSet<>();
        try (ResultSet rs = connection.getMetaData().getPrimaryKeys(catalog, schema, table)) {
            while (rs.next()) result.add(rs.getString("COLUMN_NAME"));
        }
        return result;
    }

    private static Set<String> singleColumnUniqueIndexes(Connection connection, String catalog, String schema, String table) throws SQLException {
        Map<String, List<String>> columnsByIndex = new HashMap<>();
        try (ResultSet rs = connection.getMetaData().getIndexInfo(catalog, schema, table, true, false)) {
            while (rs.next()) {
                if (rs.getBoolean("NON_UNIQUE") || rs.getShort("TYPE") == java.sql.DatabaseMetaData.tableIndexStatistic
                    || value(rs.getString("FILTER_CONDITION")) != null) continue;
                String indexName = rs.getString("INDEX_NAME");
                String columnName = rs.getString("COLUMN_NAME");
                if (indexName != null) columnsByIndex.computeIfAbsent(indexName, ignored -> new ArrayList<>()).add(columnName);
            }
        }
        Set<String> result = new HashSet<>();
        for (var columns : columnsByIndex.values()) {
            if (columns.size() == 1 && columns.getFirst() != null) result.add(columns.getFirst());
        }
        return result;
    }

    protected List<String> getCatalogs(JdbcConnector jdbcConnector) throws SQLException {
        List<String> catalogs = new ArrayList<>();
        try (Connection connection = HikariPoolManager.getConnection(jdbcConnector);
             ResultSet resultSet = connection.getMetaData().getCatalogs()) {
            while (resultSet.next()) {
                catalogs.add(resultSet.getString(CATALOG_COLUMN));
            }
        }
        return catalogs;
    }

    protected List<String> getStandardSchemas(JdbcConnector jdbcConnector) throws SQLException {
        List<String> schemas = new ArrayList<>();
        try (Connection connection = HikariPoolManager.getConnection(jdbcConnector);
             ResultSet resultSet = connection.getMetaData().getSchemas()) {
            while (resultSet.next()) {
                schemas.add(resultSet.getString(SCHEMA_COLUMN));
            }
        }
        return schemas;
    }

    /**
     * Helper to execute a query returning a single String result (e.g. SELECT DATABASE(), SELECT current_schema()).
     */
    protected String querySingleString(Connection connection, String sql) throws SQLException {
        try (Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            if (rs.next()) {
                return rs.getString(1);
            }
            return null;
        }
    }
}
