package com.dati.mcp.audit;

import com.dati.auth.authentication.User;
import com.dati.base.RequestContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@DisplayName("McpAuditTrail principal tests")
class McpAuditTrailTest {

    @TempDir
    Path spoolDir;

    private LogSpool spool;

    @BeforeEach
    void setUp() {
        spool = new LogSpool(spoolDir.toString());
    }

    @AfterEach
    void tearDown() {
        RequestContext.clear();
    }

    @Test
    @DisplayName("a published-endpoint call without a user is attributed to the service key")
    void serviceKeyPrincipal() {
        assertThat(principal()).containsExactly("SERVICE_KEY", "svc-1");
    }

    @Test
    @DisplayName("a call with a signed-in user is attributed to that user")
    void userPrincipal() {
        var user = new User();
        user.setId("u-1");
        RequestContext.setUser(user);
        assertThat(principal()).containsExactly("USER_JWT", "u-1");
    }

    @Test
    @DisplayName("records the resolved client address and the connection peer address")
    void recordsClientAndPeerAddresses() {
        RequestContext.setClientCall(new RequestContext.ClientCall(
            "203.0.113.7", "Agent/1.0", "Agent", 1, "10.0.0.5", "1.0"));

        McpAuditEvent event = recorded("svc-1");

        assertThat(event.clientIp()).isEqualTo("203.0.113.7");
        assertThat(event.peerIp()).isEqualTo("10.0.0.5");
    }

    @Test
    @DisplayName("leaves the addresses empty when the call has no client context")
    void leavesAddressesEmptyWithoutClientContext() {
        McpAuditEvent event = recorded("svc-1");

        assertThat(event.clientIp()).isNull();
        assertThat(event.peerIp()).isNull();
    }

    @Test
    @DisplayName("spools the event that overflows the queue instead of dropping it")
    void overflowIsSpooled() throws Exception {
        var store = mock(McpAuditStore.class);
        var trail = new McpAuditTrail(store, spool, 30);
        for (int i = 0; i < 4096; i++) {
            try (var call = trail.begin("svc-1", 1, "MCP_HTTP", null, "query_metric")) {
                call.failure("TOOL_NOT_FOUND", "Unknown tool");
            }
        }
        try (var call = trail.begin("svc-1", 1, "MCP_HTTP", null, "query_metric")) {
            call.failure("TOOL_NOT_FOUND", "overflowed event");
        }

        List<String> lines = Files.readAllLines(spoolDir.resolve("audit.jsonl"));
        assertThat(lines).hasSize(1);
        assertThat(lines.getFirst()).contains("overflowed event");

        trail.shutdown();
        verify(store, times(16)).insert(anyList());
        assertThat(spoolDir.resolve("audit.jsonl")).exists();
    }

    private List<String> principal() {
        McpAuditEvent event = recorded("svc-1");
        return List.of(event.principalType(), event.principalId());
    }

    @SuppressWarnings("unchecked")
    private McpAuditEvent recorded(String serviceId) {
        var store = mock(McpAuditStore.class);
        var trail = new McpAuditTrail(store, spool, 30);
        try (var call = trail.begin(serviceId, 1, "MCP_HTTP", null, "query_metric")) {
            call.failure("TOOL_NOT_FOUND", "Unknown tool");
        }
        trail.flush();
        ArgumentCaptor<List<McpAuditEvent>> rows = ArgumentCaptor.forClass(List.class);
        verify(store).insert(rows.capture());
        return rows.getValue().getFirst();
    }
}
