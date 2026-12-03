package com.dati.db;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;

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
        new JdbcConnector("not-a-url", "root", "wrong-password");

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
}
