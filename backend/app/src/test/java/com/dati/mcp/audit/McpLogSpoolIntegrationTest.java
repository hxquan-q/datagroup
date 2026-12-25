package com.dati.mcp.audit;

import com.dati.mcp.domain.service.McpUsageCollector;
import com.dati.mcp.repository.dao.McpInvocationLogDAO;
import com.dati.mcp.repository.dao.McpUsageDailyStatDAO;
import com.dati.mcp.repository.po.McpInvocationLogPO;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import javax.sql.DataSource;
import java.io.IOException;
import java.io.PrintWriter;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.logging.Logger;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {
    "dati.mcp.stats.enabled=false",
    "dati.mcp.stats.flush-interval-seconds=3600",
    "dati.mcp.audit.flush-interval-ms=3600000"
})
@ActiveProfiles("test")
@Import(McpLogSpoolIntegrationTest.GateConfig.class)
@DisplayName("MCP log spool outage and recovery integration tests")
class McpLogSpoolIntegrationTest {

    private static final String H2_URL = "jdbc:h2:mem:a5_log_spool;MODE=MySQL;DB_CLOSE_DELAY=-1";
    private static final Path SPOOL_DIR = createSpoolDirectory();

    private final JdbcTemplate probe = new JdbcTemplate(directSource());

    @Autowired
    private Gate gate;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private McpInvocationLogDAO invocationLogDAO;

    @Autowired
    private McpUsageDailyStatDAO dailyStatDAO;

    @Autowired
    private McpAuditTrail auditTrail;

    @DynamicPropertySource
    static void spoolLocation(DynamicPropertyRegistry registry) {
        registry.add("dati.mcp.log-spool-dir", SPOOL_DIR::toString);
    }

    @BeforeEach
    void reset() throws IOException {
        gate.start();
        jdbc.update("delete from mcp_invocation_log");
        jdbc.update("delete from mcp_usage_daily_stat");
        jdbc.update("delete from mcp_audit_log");
        try (Stream<Path> files = Files.list(SPOOL_DIR)) {
            for (Path file : files.toList()) {
                Files.deleteIfExists(file);
            }
        }
    }

    @AfterAll
    static void cleanSpoolDirectory() throws IOException {
        if (!Files.exists(SPOOL_DIR)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(SPOOL_DIR)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                }
            });
        }
    }

    @Test
    @DisplayName("invocation logs spool while the database is down and replay once without duplicates")
    void invocationLogsSpoolAndReplay() throws Exception {
        LogSpool spool = new LogSpool(SPOOL_DIR.toString());
        var collector = new McpUsageCollector(invocationLogDAO, dailyStatDAO, spool, true, 100);
        String longTool = "tool_" + "t".repeat(150);
        String longApp = "Claude Code " + "c".repeat(140);
        String longVersion = "2.1.7-" + "v".repeat(80);
        collector.record("svc-a5", "tools/call", longTool, "caller", "Caller", "203.0.113.7", "10.0.0.5",
            longApp, longVersion, true, 42L, "ok\0", null, null, null, null);
        collector.record("svc-a5", "tools/call", "second_tool", "caller", "Caller", "203.0.113.7", "10.0.0.5",
            "Claude Code", "2.1.7", true, 12L, null, null, null, null, null);
        collector.record("svc-a5", "tools/call", "third_tool", "caller", "Caller", "203.0.113.7", "10.0.0.5",
            "Claude Code", "2.1.7", false, 7L, "boom", null, null, null, null);

        gate.stop();
        collector.flush();

        assertThat(count("mcp_invocation_log")).isZero();
        assertThat(count("mcp_usage_daily_stat")).isZero();
        assertThat(Files.readAllLines(SPOOL_DIR.resolve("invocation.jsonl"))).hasSize(3);

        gate.start();
        collector.flush();

        assertThat(count("mcp_invocation_log")).isEqualTo(3);
        assertThat(SPOOL_DIR.resolve("invocation.jsonl")).doesNotExist();
        assertThat(SPOOL_DIR.resolve("invocation.replaying")).doesNotExist();
        assertThat(probe.queryForObject(
            "select coalesce(sum(total_calls), 0) from mcp_usage_daily_stat where service_id = 'svc-a5'", Long.class))
            .isEqualTo(3L);

        List<McpInvocationLogPO> stored = invocationLogDAO.findAll();
        assertThat(stored).hasSize(3);
        McpInvocationLogPO longRow = stored.stream()
            .filter(row -> row.getToolName().startsWith("tool_")).findFirst().orElseThrow();
        assertThat(longRow.getToolName()).isEqualTo(longTool.substring(0, 128));
        assertThat(longRow.getClientApp()).isEqualTo(longApp.substring(0, 128));
        assertThat(longRow.getClientVersion()).isEqualTo(longVersion.substring(0, 64));
        assertThat(longRow.getErrorMessage()).isEqualTo("ok");

        spool.append(LogSpool.INVOCATION, stored);
        collector.flush();

        assertThat(count("mcp_invocation_log")).isEqualTo(3);
        assertThat(invocationLogDAO.findAll()).extracting(McpInvocationLogPO::getId)
            .containsExactlyInAnyOrderElementsOf(stored.stream().map(McpInvocationLogPO::getId).toList());
        assertThat(SPOOL_DIR.resolve("invocation.jsonl")).doesNotExist();
        assertThat(SPOOL_DIR.resolve("invocation.replaying")).doesNotExist();
        assertThat(SPOOL_DIR.resolve("invocation.rejected.jsonl")).doesNotExist();
    }

    @Test
    @DisplayName("first write of new invocation logs issues only inserts")
    void firstInvocationLogWriteIssuesOnlyInserts() throws Exception {
        LogSpool spool = new LogSpool(SPOOL_DIR.toString());
        var collector = new McpUsageCollector(invocationLogDAO, dailyStatDAO, spool, true, 100);
        collector.record("svc-a5", "tools/call", "tool_a", "caller", "Caller", "203.0.113.7", "10.0.0.5",
            "Claude Code", "2.1.7", true, 42L, null, null, null, null, null);
        collector.record("svc-a5", "tools/call", "tool_b", "caller", "Caller", "203.0.113.7", "10.0.0.5",
            "Claude Code", "2.1.7", true, 12L, null, null, null, null, null);
        collector.record("svc-a5", "tools/call", "tool_c", "caller", "Caller", "203.0.113.7", "10.0.0.5",
            "Claude Code", "2.1.7", false, 7L, "boom", null, null, null, null);

        gate.recordStatements();
        collector.flush();
        List<String> statements = gate.recordedStatements().stream()
            .map(sql -> sql.toLowerCase(Locale.ROOT).replaceAll("\\s+", " "))
            .toList();

        assertThat(statements).noneMatch(sql -> sql.contains("select"));
        assertThat(statements).filteredOn(sql -> sql.contains("insert into mcp_invocation_log")).hasSize(3);
        assertThat(count("mcp_invocation_log")).isEqualTo(3);
    }

    @Test
    @DisplayName("audit events spooled during an outage replay on an empty-queue flush after recovery")
    void auditEventsReplayOnEmptyQueueFlushAfterRecovery() throws Exception {
        gate.stop();
        try (var call = auditTrail.begin("svc-a5", 1, "MCP_HTTP", null, "query_metric")) {
            call.failure("TOOL_NOT_FOUND", "Unknown tool");
        }
        auditTrail.flush();

        assertThat(count("mcp_audit_log")).isZero();
        assertThat(SPOOL_DIR.resolve("audit.jsonl")).exists();

        gate.start();
        auditTrail.flush();

        assertThat(count("mcp_audit_log")).isEqualTo(1);
        assertThat(SPOOL_DIR.resolve("audit.jsonl")).doesNotExist();
        assertThat(SPOOL_DIR.resolve("audit.replaying")).doesNotExist();
    }

    @Test
    @DisplayName("audit events spool across blocking outage cycles with a full queue and replay once")
    void auditEventsSpoolAcrossBlockingOutageCyclesAndReplay() throws Exception {
        LogSpool spool = new LogSpool(SPOOL_DIR.toString());
        var store = new McpAuditStore(jdbc, new DataSourceTransactionManager(gate), spool);
        var trail = new McpAuditTrail(store, spool, 30);

        gate.block(2000);
        for (int i = 0; i < 4097; i++) {
            try (var call = trail.begin("svc-a5", 1, "MCP_HTTP", null, "query_metric")) {
                call.failure("TOOL_NOT_FOUND", "event-" + i);
            }
        }
        trail.flush();
        trail.flush();

        assertThat(count("mcp_audit_log")).isZero();
        assertThat(Files.readAllLines(SPOOL_DIR.resolve("audit.jsonl"))).hasSize(513);

        gate.start();
        for (int i = 0; i < 16; i++) {
            trail.flush();
        }

        assertThat(count("mcp_audit_log")).isEqualTo(4097);
        assertThat(probe.queryForObject("select count(distinct id) from mcp_audit_log", Long.class))
            .isEqualTo(4097);
        assertThat(spoolFiles()).isEmpty();
    }

    @Test
    @DisplayName("audit events spool while the database is down, replay once, and isolate an invalid row")
    void auditEventsSpoolReplayAndRejectBadRow() throws Exception {
        LogSpool spool = new LogSpool(SPOOL_DIR.toString());
        var store = new McpAuditStore(jdbc, new DataSourceTransactionManager(gate), spool);
        var first = auditEvent("audit-1", "tool_" + "t".repeat(150), "SERVICE_KEY");
        var second = auditEvent("audit-2", "query_metric", "SERVICE_KEY");

        gate.stop();
        store.insert(List.of(first, second));

        assertThat(count("mcp_audit_log")).isZero();
        assertThat(Files.readAllLines(SPOOL_DIR.resolve("audit.jsonl"))).hasSize(2);

        gate.start();
        var third = auditEvent("audit-3", "list_tables", "SERVICE_KEY");
        store.insert(List.of(third));

        assertThat(count("mcp_audit_log")).isEqualTo(3);
        assertThat(SPOOL_DIR.resolve("audit.jsonl")).doesNotExist();
        assertThat(probe.queryForObject(
            "select tool_name from mcp_audit_log where id = 'audit-1'", String.class)).hasSize(128);
        assertThat(probe.queryForObject(
            "select client_ip from mcp_audit_log where id = 'audit-1'", String.class)).hasSize(45);
        assertThat(probe.queryForObject(
            "select error_message from mcp_audit_log where id = 'audit-1'", String.class)).hasSize(1024);

        spool.append(LogSpool.AUDIT, List.of(first, second, third));
        store.insert(List.of());

        assertThat(count("mcp_audit_log")).isEqualTo(3);
        assertThat(SPOOL_DIR.resolve("audit.rejected.jsonl")).doesNotExist();

        var valid = auditEvent("audit-4", "query_metric", "SERVICE_KEY");
        var invalid = auditEvent("audit-bad", "query_metric", null);
        store.insert(List.of(valid, invalid));

        assertThat(count("mcp_audit_log")).isEqualTo(4);
        assertThat(Files.readAllLines(SPOOL_DIR.resolve("audit.rejected.jsonl"))).hasSize(1);
    }

    private long count(String table) {
        return probe.queryForObject("select count(*) from " + table, Long.class);
    }

    private List<Path> spoolFiles() throws IOException {
        try (Stream<Path> files = Files.list(SPOOL_DIR)) {
            return files.toList();
        }
    }

    private static DriverManagerDataSource directSource() {
        var dataSource = new DriverManagerDataSource(H2_URL);
        dataSource.setUsername("sa");
        dataSource.setPassword("");
        return dataSource;
    }

    private static McpAuditEvent auditEvent(String id, String toolName, String principalType) {
        return new McpAuditEvent(id, id, "svc-a5", null, principalType, "p".repeat(200), "c".repeat(100),
            "q".repeat(100), "MCP_HTTP", 1, toolName, "a".repeat(10000), "s".repeat(10000), 5, 10L, 20L,
            false, "NONE", "NOT_APPLICABLE", "r".repeat(1000), "SUCCESS", "e".repeat(100), "m".repeat(2000),
            Instant.now());
    }

    private static Path createSpoolDirectory() {
        try {
            return Files.createTempDirectory("a5-log-spool-");
        } catch (IOException e) {
            throw new IllegalStateException("Could not create the spool test directory", e);
        }
    }

    @TestConfiguration
    static class GateConfig {
        @Bean
        Gate gate() {
            return new Gate(H2_URL);
        }
    }

    /** A real H2 data source that can refuse connections to simulate a database outage. */
    static final class Gate implements DataSource {
        private enum Mode {
            AVAILABLE, REFUSED, BLOCKING
        }

        private final DriverManagerDataSource delegate;
        private final ThreadLocal<List<String>> recorded = new ThreadLocal<>();
        private volatile Mode mode = Mode.AVAILABLE;
        private volatile long blockMillis;

        Gate(String url) {
            delegate = new DriverManagerDataSource(url);
            delegate.setUsername("sa");
            delegate.setPassword("");
        }

        void stop() {
            mode = Mode.REFUSED;
        }

        void start() {
            mode = Mode.AVAILABLE;
        }

        /** Refuses each connection attempt after blocking for the given time, like an unresponsive server. */
        void block(long millis) {
            blockMillis = millis;
            mode = Mode.BLOCKING;
        }

        void recordStatements() {
            recorded.set(new ArrayList<>());
        }

        List<String> recordedStatements() {
            List<String> sink = recorded.get();
            recorded.remove();
            return sink == null ? List.of() : List.copyOf(sink);
        }

        private void record(String sql) {
            List<String> sink = recorded.get();
            if (sink != null) {
                synchronized (sink) {
                    sink.add(sql);
                }
            }
        }

        private void checkAvailable() throws SQLException {
            if (mode == Mode.AVAILABLE) {
                return;
            }
            if (mode == Mode.BLOCKING) {
                try {
                    Thread.sleep(blockMillis);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new SQLException("simulated database outage interrupted", "08001", e);
                }
            }
            throw new SQLException("simulated database outage", "08001");
        }

        private Connection recording(Connection connection) {
            return (Connection) Proxy.newProxyInstance(McpLogSpoolIntegrationTest.class.getClassLoader(),
                new Class<?>[]{Connection.class}, (proxy, method, args) -> {
                    if ("prepareStatement".equals(method.getName()) && args != null && args.length > 0
                        && args[0] instanceof String sql) {
                        record(sql);
                    }
                    try {
                        return method.invoke(connection, args);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
        }

        @Override
        public Connection getConnection() throws SQLException {
            checkAvailable();
            return recording(delegate.getConnection());
        }

        @Override
        public Connection getConnection(String username, String password) throws SQLException {
            checkAvailable();
            return recording(delegate.getConnection(username, password));
        }

        @Override
        public PrintWriter getLogWriter() throws SQLException {
            return delegate.getLogWriter();
        }

        @Override
        public void setLogWriter(PrintWriter out) throws SQLException {
            delegate.setLogWriter(out);
        }

        @Override
        public void setLoginTimeout(int seconds) throws SQLException {
            delegate.setLoginTimeout(seconds);
        }

        @Override
        public int getLoginTimeout() throws SQLException {
            return delegate.getLoginTimeout();
        }

        @Override
        public Logger getParentLogger() throws SQLFeatureNotSupportedException {
            return delegate.getParentLogger();
        }

        @Override
        public <T> T unwrap(Class<T> iface) throws SQLException {
            return delegate.unwrap(iface);
        }

        @Override
        public boolean isWrapperFor(Class<?> iface) throws SQLException {
            return delegate.isWrapperFor(iface);
        }
    }
}
