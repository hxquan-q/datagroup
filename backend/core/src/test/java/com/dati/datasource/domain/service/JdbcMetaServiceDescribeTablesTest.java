package com.dati.datasource.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.datasource.domain.model.DataSource;
import com.dati.datasource.domain.service.JdbcMetaService.TableName;
import com.dati.datasource.repository.dao.DataSourceDAO;
import com.dati.db.DbType;
import com.dati.db.JdbcConnections;
import com.dati.db.JdbcConnector;
import com.dati.db.JdbcUrl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLTimeoutException;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("JdbcMetaService.describeTables")
class JdbcMetaServiceDescribeTablesTest {

    private final JdbcMetaService service = new JdbcMetaService(mock(DataSourceDAO.class));
    private final Connection jdbc = mock(Connection.class);

    @Test
    @DisplayName("reads each schema with one information_schema query on one connection")
    void readsEachMysqlSchemaWithOneQuery() throws Exception {
        PreparedStatement statement = mock(PreparedStatement.class);
        ResultSet mes = rows(new String[][]{{"orders", "id"}, {"orders", "amount"}, {"customers", "id"}});
        ResultSet ods = rows(new String[][]{{"facts", "day"}});
        when(jdbc.prepareStatement(anyString())).thenReturn(statement);
        when(statement.executeQuery()).thenReturn(mes, ods);

        Map<TableName, List<String>> described;
        try (MockedStatic<JdbcConnections> connections = connectsTo(jdbc)) {
            described = service.describeTables(target(DbType.MYSQL, "jdbc:mysql://target.example:3306/mes"), List.of(
                new TableName("mes", "orders"), new TableName("mes", "customers"), new TableName("mes", "gone"),
                new TableName("ods", "facts")));
            connections.verify(() -> JdbcConnections.withConnection(any(JdbcConnector.class), any(JdbcUrl.class),
                any(), any(Duration.class)), times(1));
        }

        assertThat(described).containsExactly(
            Map.entry(new TableName("mes", "orders"), List.of("id", "amount")),
            Map.entry(new TableName("mes", "customers"), List.of("id")),
            Map.entry(new TableName("mes", "gone"), List.of()),
            Map.entry(new TableName("ods", "facts"), List.of("day")));
        verify(jdbc, times(2)).prepareStatement(contains("information_schema.COLUMNS"));
        verify(statement).setString(1, "mes");
        verify(statement).setString(1, "ods");
        verify(jdbc, never()).getMetaData();
    }

    @Test
    @DisplayName("reads a standard schema with one metadata call and no key or index lookups")
    void readsAStandardSchemaWithOneMetadataCall() throws Exception {
        DatabaseMetaData metaData = mock(DatabaseMetaData.class);
        ResultSet columns = mock(ResultSet.class);
        when(jdbc.getMetaData()).thenReturn(metaData);
        when(metaData.getColumns(isNull(), eq("public"), eq("%"), eq("%"))).thenReturn(columns);
        when(columns.next()).thenReturn(true, true, false);
        when(columns.getString("TABLE_NAME")).thenReturn("orders", "orders");
        when(columns.getString("COLUMN_NAME")).thenReturn("id", "amount");

        Map<TableName, List<String>> described;
        try (MockedStatic<JdbcConnections> ignored = connectsTo(jdbc)) {
            described = service.describeTables(target(DbType.POSTGRESQL, "jdbc:postgresql://target.example:5432/mes"),
                List.of(new TableName("public", "orders")));
        }

        assertThat(described).containsExactly(Map.entry(new TableName("public", "orders"), List.of("id", "amount")));
        verify(metaData, times(1)).getColumns(any(), any(), any(), any());
        verify(metaData, never()).getPrimaryKeys(any(), any(), any());
        verify(metaData, never()).getIndexInfo(any(), any(), any(), anyBoolean(), anyBoolean());
    }

    @Test
    @DisplayName("running out of time after connecting reports a table structure timeout")
    void timingOutWhileReadingIsNotAConnectionTimeout() throws Exception {
        PreparedStatement statement = mock(PreparedStatement.class);
        ResultSet empty = rows(new String[0][]);
        when(jdbc.prepareStatement(anyString())).thenReturn(statement);
        when(statement.executeQuery()).thenReturn(empty);
        try (MockedStatic<JdbcConnections> connections = mockStatic(JdbcConnections.class)) {
            connections.when(() -> JdbcConnections.withConnection(any(JdbcConnector.class), any(JdbcUrl.class), any(),
                any(Duration.class))).thenAnswer(call -> {
                    call.<JdbcConnections.JdbcTask<?>>getArgument(2).execute(jdbc);
                    throw new SQLTimeoutException("Connection to target.example:3306 timed out", "08001");
                });

            assertThatThrownBy(() -> service.describeTables(target(DbType.MYSQL, "jdbc:mysql://target.example:3306/mes"),
                List.of(new TableName("mes", "orders"))))
                .isInstanceOfSatisfying(DatiException.class, failure ->
                    assertThat(failure.getCode()).isEqualTo(ErrorCode.DS_DESCRIBE_TIMEOUT));
        }
    }

    @Test
    @DisplayName("running out of time before connecting stays a connection failure")
    void timingOutBeforeConnectingStaysAConnectionFailure() {
        try (MockedStatic<JdbcConnections> connections = mockStatic(JdbcConnections.class)) {
            connections.when(() -> JdbcConnections.withConnection(any(JdbcConnector.class), any(JdbcUrl.class), any(),
                any(Duration.class))).thenThrow(new SQLTimeoutException("Connection to target.example:3306 timed out",
                    "08001"));

            assertThatThrownBy(() -> service.describeTables(target(DbType.MYSQL, "jdbc:mysql://target.example:3306/mes"),
                List.of(new TableName("mes", "orders")))).isInstanceOf(SQLTimeoutException.class);
        }
    }

    private static MockedStatic<JdbcConnections> connectsTo(Connection jdbc) {
        MockedStatic<JdbcConnections> connections = mockStatic(JdbcConnections.class);
        connections.when(() -> JdbcConnections.withConnection(any(JdbcConnector.class), any(JdbcUrl.class), any(),
            any(Duration.class))).thenAnswer(call -> call.<JdbcConnections.JdbcTask<?>>getArgument(2).execute(jdbc));
        return connections;
    }

    private static DataSource target(DbType type, String url) {
        var target = new DataSource();
        target.setType(type);
        target.setJdbcUrl(url);
        target.setUsername("reader");
        target.setPassword("unused");
        return target;
    }

    /** A result of (TABLE_NAME, COLUMN_NAME) rows read by position. */
    private static ResultSet rows(String[][] values) throws Exception {
        ResultSet rows = mock(ResultSet.class);
        int[] index = {-1};
        when(rows.next()).thenAnswer(call -> ++index[0] < values.length);
        when(rows.getString(1)).thenAnswer(call -> values[index[0]][0]);
        when(rows.getString(2)).thenAnswer(call -> values[index[0]][1]);
        return rows;
    }
}
