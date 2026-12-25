package com.dati;

import com.dati.base.EncryptionUtils;
import org.flywaydb.core.Flyway;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.stereotype.Component;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Verifies that the configured encryption key decrypts stored credentials before Flyway runs.
 * Flyway V15 encrypts MCP access keys with the current key, so a mismatch must stop startup first.
 */
@Component
public class EncryptionKeyCheck implements FlywayMigrationStrategy {

    private static final String ENCRYPTED_PREFIX = "enc:v1:";
    private static final List<EncryptedColumn> ENCRYPTED_COLUMNS = List.of(
        new EncryptedColumn("data_source", "encrypted_password"),
        new EncryptedColumn("mcp_service", "access_key"),
        new EncryptedColumn("assistant_provider", "api_key"));

    @Override
    public void migrate(Flyway flyway) {
        EncryptionUtils.requireRootSecret();
        try (Connection connection = flyway.getConfiguration().getDataSource().getConnection()) {
            for (EncryptedColumn column : ENCRYPTED_COLUMNS) {
                verifyExistingValues(connection, column);
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to verify stored credentials before migration", e);
        }
        flyway.migrate();
    }

    private static void verifyExistingValues(Connection connection, EncryptedColumn column) throws SQLException {
        if (!hasColumn(connection, column.table(), column.column())) {
            return;
        }
        String query = "select id, " + column.column() + " from " + column.table();
        try (Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery(query)) {
            while (rows.next()) {
                String value = rows.getString(2);
                if (value == null || !value.startsWith(ENCRYPTED_PREFIX)) {
                    continue;
                }
                try {
                    EncryptionUtils.decrypt(value);
                } catch (IllegalStateException e) {
                    throw new IllegalStateException("Cannot decrypt " + column.table() + "." + column.column()
                        + " for row id '" + rows.getString(1) + "': the configured encryption key"
                        + " (DATI_ENCRYPTION_KEY or the value in DATI_ENCRYPTION_KEY_FILE) does not match the"
                        + " stored credentials. For an existing deployment, set it to the current JWT_SECRET"
                        + " value.", e);
                }
            }
        }
    }

    private static boolean hasColumn(Connection connection, String table, String column) throws SQLException {
        DatabaseMetaData metadata = connection.getMetaData();
        String catalog = connection.getCatalog();
        Set<String> tableNames = caseVariants(table);
        Set<String> columnNames = caseVariants(column);
        for (String tableName : tableNames) {
            for (String columnName : columnNames) {
                try (ResultSet found = metadata.getColumns(catalog, null, tableName, columnName)) {
                    if (found.next()) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static Set<String> caseVariants(String name) {
        Set<String> variants = new LinkedHashSet<>();
        variants.add(name);
        variants.add(name.toUpperCase(Locale.ROOT));
        variants.add(name.toLowerCase(Locale.ROOT));
        return variants;
    }

    private record EncryptedColumn(String table, String column) {
    }
}
