package com.dati.datasource.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.datasource.domain.model.DataSource;
import com.dati.datasource.repository.dao.DataSourceDAO;
import com.dati.datasource.repository.mapper.DSMapper;
import com.dati.datasource.repository.po.DataSourcePO;
import com.dati.db.Column;
import com.dati.db.DbType;
import com.dati.db.ForeignKey;
import com.dati.db.HikariPoolManager;
import com.dati.db.JdbcConnections;
import com.dati.db.JdbcConnector;
import com.dati.db.JdbcUrl;
import com.dati.db.Table;
import com.dati.db.client.DbClient;
import com.dati.db.client.DbClientFactory;
import org.springframework.stereotype.Service;

import java.sql.SQLException;
import java.sql.SQLTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

@Service
public class JdbcMetaService {

    private static final Duration DESCRIBE_TIMEOUT = Duration.ofSeconds(120);

    private final DataSourceDAO dataSourceDAO;

    public JdbcMetaService(DataSourceDAO dataSourceDAO) {
        this.dataSourceDAO = dataSourceDAO;
    }

    public List<String> getSchemas(String dataSourceId) throws SQLException {
        DataSourcePO dataSourcePO = dataSourceDAO.findById(dataSourceId).orElseThrow();
        DbClient dbClient = DbClientFactory.getDbClient(dataSourcePO.getType());
        DataSource dataSource = DSMapper.toDataSource(dataSourcePO);
        return dbClient.getSchemas(new JdbcConnector(dataSource));
    }

    public List<Table> getTables(String dataSourceId, String schema) throws SQLException {
        DataSourcePO dataSourcePO = dataSourceDAO.findById(dataSourceId).orElseThrow();
        DbClient dbClient = DbClientFactory.getDbClient(dataSourcePO.getType());
        DataSource dataSource = DSMapper.toDataSource(dataSourcePO);
        return dbClient.getTables(new JdbcConnector(dataSource), schema);
    }

    public List<Column> getColumns(String dataSourceId, String schema, String table) throws SQLException {
        DataSourcePO dataSourcePO = dataSourceDAO.findById(dataSourceId).orElseThrow();
        DbClient dbClient = DbClientFactory.getDbClient(dataSourcePO.getType());
        DataSource dataSource = DSMapper.toDataSource(dataSourcePO);
        return dbClient.getColumns(new JdbcConnector(dataSource), schema, table);
    }

    public List<ForeignKey> getImportedKeys(String dataSourceId, String schema, String table) throws SQLException {
        DataSourcePO dataSourcePO = dataSourceDAO.findById(dataSourceId).orElseThrow();
        DbClient dbClient = DbClientFactory.getDbClient(dataSourcePO.getType());
        DataSource dataSource = DSMapper.toDataSource(dataSourcePO);
        return dbClient.getImportedKeys(new JdbcConnector(dataSource), schema, table);
    }

    public List<String> sampleColumnValues(String dataSourceId, String schema, String table, String column, int limit)
            throws SQLException {
        DataSourcePO dataSourcePO = dataSourceDAO.findById(dataSourceId).orElseThrow();
        JdbcConnector jdbcConnector = new JdbcConnector(DSMapper.toDataSource(dataSourcePO));
        try (var connection = HikariPoolManager.getConnection(jdbcConnector);
             var statement = connection.createStatement()) {
            String quote = connection.getMetaData().getIdentifierQuoteString();
            String qualified = quoted(table, quote);
            if (schema != null && !schema.isBlank()) qualified = quoted(schema, quote) + "." + qualified;
            String sql = "SELECT DISTINCT " + quoted(column, quote) + " FROM " + qualified + " LIMIT " + limit;
            var values = new ArrayList<String>();
            try (var rows = statement.executeQuery(sql)) {
                while (rows.next()) {
                    Object value = rows.getObject(1);
                    if (value != null) values.add(value.toString());
                }
            }
            return values;
        }
    }

    private static String quoted(String identifier, String quote) {
        return quote + identifier.replace(quote, quote + quote) + quote;
    }

    /** A table addressed by schema and exact name. */
    public record TableName(String schema, String name) {
    }

    /**
     * Reads the column names of each table over one short-lived connection, so no pool is created for a
     * connection that may never be saved. Each schema is read with one metadata query, however many tables it
     * holds. A table that does not exist maps to an empty list. Running out of time after the connection opened
     * fails with {@link ErrorCode#DS_DESCRIBE_TIMEOUT}; failing to connect surfaces as the {@link SQLException}.
     */
    public Map<TableName, List<String>> describeTables(DataSource connection, Collection<TableName> tables)
            throws SQLException {
        DbClient dbClient = DbClientFactory.getDbClient(connection.getType());
        if (dbClient == null) {
            throw new DatiException(ErrorCode.DS_UNSUPPORTED_TYPE, connection.getType());
        }
        JdbcUrl url = JdbcUrl.parse(connection.getJdbcUrl(), connection.getType());
        Set<String> schemas = tables.stream().map(TableName::schema).collect(Collectors.toCollection(LinkedHashSet::new));
        AtomicBoolean connected = new AtomicBoolean();
        Map<String, Map<String, List<String>>> columnsBySchema;
        try {
            columnsBySchema = JdbcConnections.withConnection(new JdbcConnector(connection), url, jdbc -> {
                connected.set(true);
                Map<String, Map<String, List<String>>> read = new HashMap<>();
                for (String schema : schemas) {
                    read.put(schema, dbClient.getColumnNames(jdbc, schema));
                }
                return read;
            }, DESCRIBE_TIMEOUT);
        } catch (SQLTimeoutException e) {
            if (connected.get()) {
                throw new DatiException(ErrorCode.DS_DESCRIBE_TIMEOUT, url.endpoint(), DESCRIBE_TIMEOUT.toSeconds());
            }
            throw e;
        }
        Map<TableName, List<String>> described = new LinkedHashMap<>();
        for (TableName table : tables) {
            described.put(table, columnsBySchema.get(table.schema()).getOrDefault(table.name(), List.of()));
        }
        return described;
    }

    /**
     * Connects to the database described by {@code connector} and returns its current schema.
     * The URL is validated against {@code dbType} before any network call; failures surface as
     * {@link DatiException} (validation) or {@link SQLException} (connection/query).
     */
    public String resolveCurrentSchema(JdbcConnector connector, DbType dbType) throws SQLException {
        DbClient dbClient = DbClientFactory.getDbClient(dbType);
        if (dbClient == null) {
            throw new DatiException(ErrorCode.DS_UNSUPPORTED_TYPE, dbType);
        }
        JdbcUrl url = JdbcUrl.parse(connector.jdbcUrl(), dbType);
        return JdbcConnections.withConnection(connector, url, dbClient::getCurrentSchema);
    }
}
