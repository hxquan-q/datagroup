package com.dati.mcp.audit;

import com.dati.auth.authentication.User;
import com.dati.base.RequestContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

@DisplayName("McpAuditTrail principal tests")
class McpAuditTrailTest {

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

    @SuppressWarnings("unchecked")
    private static List<String> principal() {
        var store = mock(McpAuditStore.class);
        var trail = new McpAuditTrail(store, 30);
        try (var call = trail.begin("svc-1", 1, "MCP_HTTP", null, "query_metric")) {
            call.failure("TOOL_NOT_FOUND", "Unknown tool");
        }
        trail.flush();
        ArgumentCaptor<List<McpAuditEvent>> rows = ArgumentCaptor.forClass(List.class);
        verify(store).insert(rows.capture());
        McpAuditEvent event = rows.getValue().getFirst();
        return List.of(event.principalType(), event.principalId());
    }
}
