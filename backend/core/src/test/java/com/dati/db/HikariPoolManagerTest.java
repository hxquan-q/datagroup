package com.dati.db;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.SQLExceptionOverride;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.sql.SQLTimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("HikariPoolManager unit tests")
class HikariPoolManagerTest {

    @Test
    void queryPoolsAreReadOnlyAndIsolatedEvenWhenJdbcCredentialsMatch() throws SQLException {
        var connector = new JdbcConnector("jdbc:h2:mem:query_pool_test", "sa", "");
        try {
            var first = HikariPoolManager.getQueryDataSource("first", connector);
            assertSame(first, HikariPoolManager.getQueryDataSource("first", connector));
            assertNotSame(first, HikariPoolManager.getQueryDataSource("second", connector));
            assertNotSame(first, HikariPoolManager.getDataSource(connector));
            assertTrue(first.isReadOnly());
            assertEquals(0, first.getMinimumIdle());
            assertTrue(first.getIdleTimeout() > 0);
            assertEquals(8, first.getMaximumPoolSize());
            assertEquals(10_000, first.getConnectionTimeout());
        } finally {
            HikariPoolManager.close(connector);
        }
    }

    // 指向本机一个大概率无人监听的端口，连接会立即被拒绝，从而触发 Hikari 连接池初始化失败
    private static final JdbcConnector UNREACHABLE_CONNECTOR =
        new JdbcConnector("jdbc:mysql://127.0.0.1:1/test_db", "root", "wrong-password");

    // Hikari validates the URL/driver before pool initialization and throws a RuntimeException
    private static final JdbcConnector INVALID_URL_CONNECTOR =
        new JdbcConnector("jdbc:mysql://[bad", "root", "wrong-password");

    @AfterEach
    void cleanup() {
        HikariPoolManager.close(UNREACHABLE_CONNECTOR);
        HikariPoolManager.close(INVALID_URL_CONNECTOR);
    }

    @Test
    @DisplayName("getDataSource - converts pool init failure to SQLException instead of raw RuntimeException")
    void getDataSource_shouldWrapPoolInitializationExceptionAsSQLException() {
        assertThrows(SQLException.class, () -> HikariPoolManager.getDataSource(UNREACHABLE_CONNECTOR));
    }

    @Test
    @DisplayName("getConnection - converts pool init failure to SQLException")
    void getConnection_shouldWrapPoolInitializationExceptionAsSQLException() {
        assertThrows(SQLException.class, () -> HikariPoolManager.getConnection(UNREACHABLE_CONNECTOR));
    }

    @Test
    @DisplayName("getDataSource - converts driver/URL validation failure to SQLException")
    void getDataSource_shouldWrapDriverLoadFailureAsSQLException() {
        assertThrows(SQLException.class, () -> HikariPoolManager.getDataSource(INVALID_URL_CONNECTOR));
    }

    @Test
    @DisplayName("pools reject a stored URL with a disallowed parameter before opening any connection")
    void poolsRejectStoredUrlWithDisallowedParameter() {
        var connector = new JdbcConnector(
                "jdbc:mysql://127.0.0.1:1/test_db?allowLoadLocalInfile=true", "root", "password");
        try {
            assertThatThrownBy(() -> HikariPoolManager.getDataSource(connector))
                    .isInstanceOfSatisfying(DatiException.class, error ->
                            assertThat(error.getCode()).isEqualTo(ErrorCode.DS_CONNECTION_PARAMETER_NOT_ALLOWED));
            assertThatThrownBy(() -> HikariPoolManager.getQueryDataSource("disallowed-param", connector))
                    .isInstanceOfSatisfying(DatiException.class, error ->
                            assertThat(error.getCode()).isEqualTo(ErrorCode.DS_CONNECTION_PARAMETER_NOT_ALLOWED));
        } finally {
            HikariPoolManager.close(connector);
        }
    }

    @Test
    @DisplayName("pools still accept an H2 test URL that contains semicolon options")
    void poolsAcceptH2UrlWithSemicolonOptions() throws SQLException {
        var connector = new JdbcConnector(
                "jdbc:h2:mem:allowed_h2_options;DB_CLOSE_DELAY=-1;MODE=MySQL", "sa", "");
        try {
            assertSame(HikariPoolManager.getDataSource(connector), HikariPoolManager.getDataSource(connector));
        } finally {
            HikariPoolManager.close(connector);
        }
    }

    @Test
    @DisplayName("MariaDB pool config disables LOCAL INFILE")
    void mariaDbPoolConfigDisablesLocalInfile() {
        HikariConfig config = HikariPoolManager.buildConfig(
                new JdbcConnector("jdbc:mariadb://127.0.0.1:3306/test_db", "root", "password"));

        assertEquals("false", config.getDataSourceProperties().getProperty("allowLocalInfile"));
    }

    @Test
    @DisplayName("pools reject JDBC URLs whose prefix is neither H2 nor a supported type")
    void poolsRejectUnknownJdbcPrefixes() {
        for (String jdbcUrl : new String[] {
            "jdbc:oracle:thin:@localhost:1521:xe",
            "jdbc:mysql:loadbalance://localhost:3306/test_db"
        }) {
            var connector = new JdbcConnector(jdbcUrl, "root", "password");
            try {
                assertThatThrownBy(() -> HikariPoolManager.getDataSource(connector))
                        .isInstanceOfSatisfying(DatiException.class, error ->
                                assertThat(error.getCode()).isEqualTo(ErrorCode.DS_UNSUPPORTED_TYPE));
                assertThatThrownBy(() -> HikariPoolManager.getQueryDataSource("unknown-prefix", connector))
                        .isInstanceOfSatisfying(DatiException.class, error ->
                                assertThat(error.getCode()).isEqualTo(ErrorCode.DS_UNSUPPORTED_TYPE));
            } finally {
                HikariPoolManager.close(connector);
            }
        }
    }

    @Test
    @DisplayName("pools recognize the type after trimming leading whitespace")
    void poolsTrimLeadingWhitespaceBeforeDetectingType() {
        var connector = new JdbcConnector(
                "  jdbc:mysql://127.0.0.1:1/test_db?allowLoadLocalInfile=true", "root", "password");
        try {
            assertThatThrownBy(() -> HikariPoolManager.getDataSource(connector))
                    .isInstanceOfSatisfying(DatiException.class, error ->
                            assertThat(error.getCode()).isEqualTo(ErrorCode.DS_CONNECTION_PARAMETER_NOT_ALLOWED));
        } finally {
            HikariPoolManager.close(connector);
        }
    }

    @Test
    @DisplayName("query pool failure policy evicts timed-out and streaming-poisoned connections")
    void queryPoolEvictsTimedOutAndStreamingPoisonedConnections() throws SQLException {
        var connector = new JdbcConnector("jdbc:h2:mem:query_evict_policy_test", "sa", "");
        try {
            var pool = HikariPoolManager.getQueryDataSource("evict-test", connector);
            SQLExceptionOverride policy = pool.getExceptionOverride();
            assertEquals(SQLExceptionOverride.Override.MUST_EVICT,
                policy.adjudicate(new SQLTimeoutException("Query timed out")));
            assertEquals(SQLExceptionOverride.Override.MUST_EVICT,
                policy.adjudicate(new SQLException("Query execution was interrupted, maximum statement execution time exceeded", "70100", 3024)));
            assertEquals(SQLExceptionOverride.Override.MUST_EVICT,
                policy.adjudicate(new SQLException("canceling statement due to statement timeout", "57014")));
            assertEquals(SQLExceptionOverride.Override.MUST_EVICT,
                policy.adjudicate(new SQLException("Streaming result set com.mysql.cj.protocol.a.result.ResultsetRowsStreaming@1 is still active")));
            assertEquals(SQLExceptionOverride.Override.CONTINUE_EVICT,
                policy.adjudicate(new SQLException("Unknown column 'foo' in 'field list'", "42S22", 1054)));
        } finally {
            HikariPoolManager.close(connector);
        }
    }
}
