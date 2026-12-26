package com.dati.mcp.audit;

import com.dati.mcp.domain.service.McpUsageCollector;
import com.dati.mcp.repository.dao.McpInvocationLogDAO;
import com.dati.mcp.repository.dao.McpUsageDailyStatDAO;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import javax.sql.DataSource;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/** Exercises the spool with a real MySQL server, HikariCP pool and Spring exception translation. */
@EnabledIfEnvironmentVariable(named = "DATI_TEST_MYSQL_URL", matches = "jdbc:mysql:.*")
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@DisplayName("MCP log spool real MySQL interruption tests")
class McpLogSpoolMysqlTest {

    private static final String CREATE_INVOCATION_LOG = """
        create table mcp_invocation_log (
            row_count integer,
            success bit not null,
            created_at datetime(6) not null,
            duration_ms bigint not null,
            updated_at datetime(6) not null,
            stat_date varchar(10) not null,
            method varchar(32) not null,
            id varchar(36) not null,
            client_ip varchar(45),
            peer_ip varchar(45),
            caller_id varchar(64),
            caller_name varchar(64),
            client_app varchar(128),
            client_version varchar(64),
            created_by varchar(64),
            service_id varchar(64) not null,
            tool_name varchar(128),
            updated_by varchar(64),
            metric_code varchar(128),
            error_message varchar(512),
            executed_sql TEXT,
            request_params TEXT,
            primary key (id)
        ) engine=InnoDB
        """;
    private static final String CREATE_DAILY_STAT = """
        create table mcp_usage_daily_stat (
            created_at datetime(6) not null,
            failed_calls bigint not null,
            max_duration_ms bigint not null,
            success_calls bigint not null,
            total_calls bigint not null,
            total_duration_ms bigint not null,
            updated_at datetime(6) not null,
            stat_date varchar(10) not null,
            id varchar(36) not null,
            created_by varchar(64),
            service_id varchar(64) not null,
            tool_name varchar(128) not null,
            updated_by varchar(64),
            primary key (id),
            unique key uk_mcp_stat_svc_tool_date (service_id, tool_name, stat_date)
        ) engine=InnoDB
        """;
    private static final String CREATE_AUDIT_LOG = """
        create table mcp_audit_log (
            id varchar(36) primary key,
            trace_id varchar(64) not null,
            service_id varchar(36),
            subject_id varchar(36),
            principal_type varchar(16) not null,
            principal_id varchar(128),
            channel varchar(24) not null,
            snapshot_version integer,
            tool_name varchar(128),
            generated_sql text,
            duration_ms bigint not null,
            scanned_rows bigint,
            returned_rows bigint,
            truncated boolean not null,
            cache_level varchar(8) not null,
            guardrail_status varchar(64) not null,
            guardrail_reason varchar(512),
            status varchar(16) not null,
            error_code varchar(64),
            created_at timestamp(6) not null,
            arguments text,
            error_message varchar(1024),
            client_ip varchar(45),
            peer_ip varchar(45)
        ) engine=InnoDB
        """;

    @TempDir
    Path spoolDir;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private McpInvocationLogDAO invocationLogDAO;

    @Autowired
    private McpUsageDailyStatDAO dailyStatDAO;

    private JdbcTemplate jdbc;
    private JdbcTemplate probe;
    private LogSpool spool;

    @DynamicPropertySource
    static void mysqlProperties(DynamicPropertyRegistry registry) {
        System.setProperty("com.zaxxer.hikari.aliveBypassWindowMs", "600000");
        registry.add("spring.datasource.url", () -> env("DATI_TEST_MYSQL_URL", ""));
        registry.add("spring.datasource.username", () -> env("DATI_TEST_MYSQL_USERNAME", "root"));
        registry.add("spring.datasource.password", () -> env("DATI_TEST_MYSQL_PASSWORD", ""));
        registry.add("spring.datasource.driver-class-name", () -> "com.mysql.cj.jdbc.Driver");
        registry.add("spring.datasource.hikari.maximum-pool-size", () -> "2");
        registry.add("spring.datasource.hikari.minimum-idle", () -> "2");
        registry.add("spring.datasource.hikari.connection-timeout", () -> "3000");
        registry.add("spring.datasource.hikari.validation-timeout", () -> "1000");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "none");
    }

    @AfterAll
    static void clearBypassProperty() {
        System.clearProperty("com.zaxxer.hikari.aliveBypassWindowMs");
    }

    @BeforeEach
    void resetTables() throws SQLException {
        try (Connection connection = adminConnection(); Statement statement = connection.createStatement()) {
            statement.execute("drop table if exists mcp_invocation_log");
            statement.execute("drop table if exists mcp_usage_daily_stat");
            statement.execute("drop table if exists mcp_audit_log");
            statement.execute(CREATE_INVOCATION_LOG);
            statement.execute(CREATE_DAILY_STAT);
            statement.execute(CREATE_AUDIT_LOG);
        }
        jdbc = new JdbcTemplate(dataSource);
        var direct = new DriverManagerDataSource(env("DATI_TEST_MYSQL_URL", ""),
            env("DATI_TEST_MYSQL_USERNAME", "root"), env("DATI_TEST_MYSQL_PASSWORD", ""));
        probe = new JdbcTemplate(direct);
        spool = new LogSpool(spoolDir.toString());
    }

    @Test
    @DisplayName("killed connections spool the invocation batch and replay it after reconnection")
    void killedConnectionsSpoolInvocationLogsAndReplay() throws Exception {
        var retrying = new LogSpool(spoolDir.toString(), Duration.ofMillis(50));
        var collector = new McpUsageCollector(invocationLogDAO, dailyStatDAO, retrying, true, 100);
        recordInvocations(collector, 3);

        killPoolConnections();

        collector.flush();

        assertThat(count("mcp_invocation_log")).isZero();
        assertThat(Files.readAllLines(spoolDir.resolve("invocation.jsonl"))).hasSize(3);
        assertThat(spoolDir.resolve("invocation.rejected.jsonl")).doesNotExist();

        dropDeadPoolConnections();
        awaitReplay("mcp_invocation_log", 3, "invocation", collector::flush);

        assertThat(count("mcp_invocation_log")).isEqualTo(3);
        assertThat(distinctCount("mcp_invocation_log")).isEqualTo(3);
        assertThat(spoolDir.resolve("invocation.rejected.jsonl")).doesNotExist();
        assertThat(spoolFiles()).isEmpty();
    }

    @Test
    @DisplayName("killed connections spool the audit batch and replay it after reconnection")
    void killedConnectionsSpoolAuditLogsAndReplay() throws Exception {
        var retrying = new LogSpool(spoolDir.toString(), Duration.ofMillis(50));
        var store = new McpAuditStore(jdbc, transactionManager, retrying);
        var trail = new McpAuditTrail(store, retrying, 30);
        recordAuditEvents(trail, 3);

        killPoolConnections();

        trail.flush();

        assertThat(count("mcp_audit_log")).isZero();
        assertThat(Files.readAllLines(spoolDir.resolve("audit.jsonl"))).hasSize(3);
        assertThat(spoolDir.resolve("audit.rejected.jsonl")).doesNotExist();

        dropDeadPoolConnections();
        awaitReplay("mcp_audit_log", 3, "audit", trail::flush);

        assertThat(count("mcp_audit_log")).isEqualTo(3);
        assertThat(distinctCount("mcp_audit_log")).isEqualTo(3);
        assertThat(spoolDir.resolve("audit.rejected.jsonl")).doesNotExist();
        assertThat(spoolFiles()).isEmpty();
    }

    @Test
    @DisplayName("blocked invocation writes fill the queue and replay every log once after the lock is released")
    void blockedInvocationWritesFillQueueAndReplay() throws Exception {
        var collector = new McpUsageCollector(invocationLogDAO, dailyStatDAO, spool, true, 100);
        int total = 10200;

        try (Connection lockConnection = adminConnection(); Statement lock = lockConnection.createStatement()) {
            lock.execute("LOCK TABLES mcp_invocation_log WRITE");
            try {
                recordInvocations(collector, total);
                assertThat(Files.exists(spoolDir.resolve("invocation.jsonl"))).isTrue();
                assertThat(Files.readAllLines(spoolDir.resolve("invocation.jsonl"))).isNotEmpty();
            } finally {
                lock.execute("UNLOCK TABLES");
            }
        }

        awaitLogs("mcp_invocation_log", total, "invocation");

        assertThat(count("mcp_invocation_log")).isEqualTo(total);
        assertThat(distinctCount("mcp_invocation_log")).isEqualTo(total);
        assertThat(spoolDir.resolve("invocation.rejected.jsonl")).doesNotExist();
        assertThat(spoolFiles()).isEmpty();
    }

    @Test
    @DisplayName("blocked audit writes fill the queue and replay every event once after the lock is released")
    void blockedAuditWritesFillQueueAndReplay() throws Exception {
        var store = new McpAuditStore(jdbc, transactionManager, spool);
        var trail = new McpAuditTrail(store, spool, 30);
        int total = 4097;

        Thread flusher = null;
        try (Connection lockConnection = adminConnection(); Statement lock = lockConnection.createStatement()) {
            lock.execute("LOCK TABLES mcp_audit_log WRITE");
            try {
                recordAuditEvents(trail, total);
                assertThat(Files.readAllLines(spoolDir.resolve("audit.jsonl"))).hasSize(1);
                flusher = new Thread(trail::flush, "audit-flush");
                flusher.start();
                Thread.sleep(300);
            } finally {
                lock.execute("UNLOCK TABLES");
            }
        }
        if (flusher != null) {
            flusher.join(15000);
            assertThat(flusher.isAlive()).isFalse();
        }
        for (int i = 0; i < 16; i++) {
            trail.flush();
        }

        assertThat(count("mcp_audit_log")).isEqualTo(total);
        assertThat(distinctCount("mcp_audit_log")).isEqualTo(total);
        assertThat(spoolDir.resolve("audit.rejected.jsonl")).doesNotExist();
        assertThat(spoolFiles()).isEmpty();
    }

    private void recordInvocations(McpUsageCollector collector, int count) {
        for (int i = 0; i < count; i++) {
            collector.record("svc-a5", "tools/call", "tool_a", "caller", "Caller", "203.0.113.7", "10.0.0.5",
                "Claude Code", "2.1.7", true, 5L, null, null, null, null, null);
        }
    }

    private void recordAuditEvents(McpAuditTrail trail, int count) {
        for (int i = 0; i < count; i++) {
            try (var call = trail.begin("svc-a5", 1, "MCP_HTTP", null, "query_metric")) {
                call.failure("TOOL_NOT_FOUND", "event-" + i);
            }
        }
    }

    private void killPoolConnections() throws SQLException {
        Set<Long> ids = new LinkedHashSet<>();
        try (Connection first = dataSource.getConnection(); Connection second = dataSource.getConnection()) {
            ids.add(connectionId(first));
            ids.add(connectionId(second));
        }
        try (Connection admin = adminConnection(); Statement statement = admin.createStatement()) {
            for (long id : ids) {
                statement.execute("KILL CONNECTION " + id);
            }
        }
    }

    private void dropDeadPoolConnections() {
        assertThat(dataSource).isInstanceOf(HikariDataSource.class);
        ((HikariDataSource) dataSource).getHikariPoolMXBean().softEvictConnections();
    }

    private long connectionId(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery("select connection_id()")) {
            result.next();
            return result.getLong(1);
        }
    }

    private void awaitReplay(String table, long expected, String stream, Runnable flush) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
        while (System.nanoTime() < deadline) {
            flush.run();
            boolean pendingGone = Files.notExists(spoolDir.resolve(stream + ".jsonl"))
                && Files.notExists(spoolDir.resolve(stream + ".replaying"));
            if (pendingGone && count(table) == expected) {
                return;
            }
            Thread.sleep(25);
        }
        throw new AssertionError("Timed out replaying " + expected + " rows into " + table
            + "; rows=" + count(table) + ", files=" + spoolFiles());
    }

    private void awaitLogs(String table, long expected, String stream) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (System.nanoTime() < deadline) {
            boolean pendingGone = Files.notExists(spoolDir.resolve(stream + ".jsonl"))
                && Files.notExists(spoolDir.resolve(stream + ".replaying"));
            if (pendingGone && count(table) == expected) {
                return;
            }
            Thread.sleep(25);
        }
        throw new AssertionError("Timed out waiting for " + expected + " rows in " + table
            + "; rows=" + count(table) + ", files=" + spoolFiles());
    }

    private long count(String table) {
        return probe.queryForObject("select count(*) from " + table, Long.class);
    }

    private long distinctCount(String table) {
        return probe.queryForObject("select count(distinct id) from " + table, Long.class);
    }

    private List<Path> spoolFiles() throws IOException {
        try (Stream<Path> files = Files.list(spoolDir)) {
            return files.toList();
        }
    }

    private static Connection adminConnection() throws SQLException {
        return DriverManager.getConnection(env("DATI_TEST_MYSQL_URL", ""),
            env("DATI_TEST_MYSQL_USERNAME", "root"),
            env("DATI_TEST_MYSQL_PASSWORD", ""));
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null ? fallback : value;
    }
}
