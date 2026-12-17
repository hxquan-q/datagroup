package com.dati.mcp.server.endpoint;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("McpClientRegistry tests")
class McpClientRegistryTest {

    private McpClientRegistry registry;

    @BeforeEach
    void setUp() {
        registry = new McpClientRegistry();
    }

    @Test
    @DisplayName("a remembered clientInfo names the application even when its version is stripped")
    void rememberedClientInfoIdentifiesTheCall() {
        registry.remember("svc-1", "10.0.0.1", "curl/8.5.0", "WorkBuddy 2.0");

        assertThat(registry.resolveApp("svc-1", "10.0.0.1", "curl/8.5.0")).isEqualTo("WorkBuddy");
    }

    @Test
    @DisplayName("a handshake naming no application leaves the user agent as the answer")
    void blankClientInfoFallsBackToUserAgent() {
        registry.remember("svc-1", "10.0.0.1", "cursor/1.2.0", "  ");

        assertThat(registry.resolveApp("svc-1", "10.0.0.1", "cursor/1.2.0")).isEqualTo("cursor/1.2.0");
    }

    @Test
    @DisplayName("without a handshake the truncated user agent identifies the call")
    void userAgentAloneIdentifiesTheCall() {
        String longAgent = "u".repeat(200);

        assertThat(registry.resolveApp("svc-1", "10.0.0.1", longAgent)).hasSize(128);
    }

    @Test
    @DisplayName("a blank user agent without a handshake identifies no application")
    void noHeadersIdentifyNoApplication() {
        assertThat(registry.resolveApp("svc-1", "10.0.0.1", null)).isNull();
        assertThat(registry.resolveApp("svc-1", "10.0.0.1", "   ")).isNull();
    }

    @Test
    @DisplayName("another service, address, or user agent is not the remembered caller")
    void identityIsKeyed() {
        registry.remember("svc-1", "10.0.0.1", "cursor/1.2.0", "WorkBuddy");

        assertThat(registry.resolveApp("svc-2", "10.0.0.1", "cursor/1.2.0")).isEqualTo("cursor/1.2.0");
        assertThat(registry.resolveApp("svc-1", "10.0.0.2", "cursor/1.2.0")).isEqualTo("cursor/1.2.0");
        assertThat(registry.resolveApp("svc-1", "10.0.0.1", "vscode/1.90")).isEqualTo("vscode/1.90");
    }

    @Test
    @DisplayName("a later handshake replaces the remembered application")
    void laterHandshakeReplacesApplication() {
        registry.remember("svc-1", "10.0.0.1", "cursor/1.2.0", "Cursor");
        registry.remember("svc-1", "10.0.0.1", "cursor/1.2.0", "Claude Code");

        assertThat(registry.resolveApp("svc-1", "10.0.0.1", "cursor/1.2.0")).isEqualTo("Claude");
    }

    @Test
    @DisplayName("the remembered name never exceeds the stored column width")
    void appNameIsTruncated() {
        registry.remember("svc-1", "10.0.0.1", "cursor/1.2.0", "n".repeat(200));

        assertThat(registry.resolveApp("svc-1", "10.0.0.1", "cursor/1.2.0")).hasSize(128);
    }
}