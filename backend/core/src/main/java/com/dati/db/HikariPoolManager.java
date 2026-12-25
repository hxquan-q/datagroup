package com.dati.db;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Scheduler;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.SQLExceptionOverride;
import lombok.extern.slf4j.Slf4j;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
public class HikariPoolManager {

    // avoid instantiation
    private HikariPoolManager() {
    }

    private static final SQLExceptionOverride QUERY_FAILURE_POLICY = new SQLExceptionOverride() {
        @java.lang.Override
        public SQLExceptionOverride.Override adjudicate(SQLException failure) {
            return JdbcFailures.isConnectionFailure(failure) || JdbcFailures.isQuerySessionPoisoned(failure)
                ? SQLExceptionOverride.Override.MUST_EVICT
                : SQLExceptionOverride.Override.CONTINUE_EVICT;
        }
    };

    private static final Map<JdbcConnector, HikariDataSource> POOLS = new ConcurrentHashMap<>();
    private static final Cache<QueryPoolKey, HikariDataSource> QUERY_POOLS = Caffeine.newBuilder()
        .expireAfterAccess(Duration.ofMinutes(30))
        .scheduler(Scheduler.systemScheduler())
        .removalListener((QueryPoolKey key, HikariDataSource pool, com.github.benmanes.caffeine.cache.RemovalCause cause) -> {
            if (pool != null) pool.close();
        })
        .build();

    private record QueryPoolKey(String dataSourceId, JdbcConnector connector) {}

    static {
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try {
                closeAll();
            } catch (Exception e) {
                log.warn("Error closing all data sources on shutdown", e);
            }
        }, "HikariPoolManager-shutdown"));
    }


    static HikariConfig buildConfig(JdbcConnector jdbcConnector) {
        HikariConfig cfg = new HikariConfig();
        cfg.setJdbcUrl(jdbcConnector.jdbcUrl());
        cfg.setUsername(jdbcConnector.username());
        cfg.setPassword(jdbcConnector.password());
        if (DbType.fromUrl(jdbcConnector.jdbcUrl()) == DbType.MARIADB) {
            cfg.addDataSourceProperty("allowLocalInfile", "false");
        }
        cfg.setMaximumPoolSize(10);
        cfg.setMinimumIdle(0);
        cfg.setConnectionTimeout(10_000);
        cfg.setIdleTimeout(60000);
        cfg.setMaxLifetime(1800000);
        return cfg;
    }

    private static void requireAllowedParameters(JdbcConnector jdbcConnector) {
        String raw = jdbcConnector.jdbcUrl() == null ? "" : jdbcConnector.jdbcUrl().trim();
        if (raw.toLowerCase(Locale.ROOT).startsWith("jdbc:h2:")) {
            return;
        }
        DbType type = DbType.fromUrl(raw);
        if (type == null) {
            throw new DatiException(ErrorCode.DS_UNSUPPORTED_TYPE, unsupportedScheme(raw));
        }
        JdbcUrl.requireAllowedParameters(raw, type);
    }

    private static String unsupportedScheme(String raw) {
        if (!raw.regionMatches(true, 0, "jdbc:", 0, 5)) {
            return "unknown";
        }
        int end = raw.indexOf(':', 5);
        int slash = raw.indexOf('/', 5);
        if (end < 0 || (slash >= 0 && slash < end)) {
            end = slash;
        }
        return end > 5 ? "jdbc:" + raw.substring(5, end) : "unknown";
    }

    /**
     * Hikari config validation/driver loading failures (e.g. unparseable jdbcUrl, missing driver)
     * and pool initialization failures (auth/network) are converted to SQLException so callers can
     * uniformly map them to 4xx business errors. A URL with an unknown scheme fails with
     * {@code DS_UNSUPPORTED_TYPE} and a URL carrying a disallowed connection parameter fails with
     * {@code DS_CONNECTION_PARAMETER_NOT_ALLOWED}, both before the pool is created.
     */
    public static HikariDataSource getDataSource(JdbcConnector jdbcConnector) throws SQLException {
        requireAllowedParameters(jdbcConnector);
        HikariDataSource existing = POOLS.get(jdbcConnector);
        if (existing != null) {
            return existing;
        }
        HikariDataSource created;
        try {
            created = new HikariDataSource(buildConfig(jdbcConnector));
        } catch (RuntimeException e) {
            throw new SQLException("Failed to initialize connection pool: " + e.getMessage(), e);
        }
        HikariDataSource prior = POOLS.putIfAbsent(jdbcConnector, created);
        if (prior != null) {
            created.close();
            return prior;
        }
        return created;
    }

    public static Connection getConnection(JdbcConnector jdbcConnector) throws SQLException {
        HikariDataSource hds = getDataSource(jdbcConnector);
        return hds.getConnection();
    }

    public static Connection getQueryConnection(String dataSourceId, JdbcConnector connector) throws SQLException {
        return getQueryDataSource(dataSourceId, connector).getConnection();
    }

    /** Evicts a query connection from its pool when a timeout or driver streaming error leaves its session dirty. */
    public static void evictQueryConnection(String dataSourceId, JdbcConnector connector, Connection connection) {
        if (connection == null) {
            return;
        }
        HikariDataSource pool = QUERY_POOLS.getIfPresent(new QueryPoolKey(dataSourceId, connector));
        if (pool != null) {
            pool.evictConnection(connection);
        }
    }

    static HikariDataSource getQueryDataSource(String dataSourceId, JdbcConnector connector) throws SQLException {
        requireAllowedParameters(connector);
        try {
            return QUERY_POOLS.get(new QueryPoolKey(dataSourceId, connector), key -> {
                HikariConfig config = buildConfig(key.connector());
                config.setReadOnly(true);
                config.setExceptionOverride(QUERY_FAILURE_POLICY);
                config.setMaximumPoolSize(8);
                config.setInitializationFailTimeout(-1);
                return new HikariDataSource(config);
            });
        } catch (RuntimeException e) {
            throw new SQLException("Failed to initialize query connection pool", e);
        }
    }

    public static void close(JdbcConnector jdbcConnector) {
        QUERY_POOLS.asMap().keySet().removeIf(key -> key.connector().equals(jdbcConnector));
        HikariDataSource ds = POOLS.remove(jdbcConnector);
        if (ds != null) {
            try {
                ds.close();
            } catch (Exception e) {
                log.warn("Error closing data source for {}", jdbcConnector, e);
            }
        }
    }

    public static void closeAll() {
        QUERY_POOLS.invalidateAll();
        // 拿快照，避免遍历中修改并发问题
        for (Map.Entry<JdbcConnector, HikariDataSource> entry : POOLS.entrySet()) {
            try {
                entry.getValue().close();
            } catch (Exception e) {
                log.warn("Error closing data source for {}", entry.getKey(), e);
            }
        }
        POOLS.clear();
    }


}
