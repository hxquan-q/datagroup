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
    @DisplayName("a remembered clientInfo keeps the full application name")
    void rememberedClientInfoIdentifiesTheCall() {
        registry.remember("svc-1", "10.0.0.1", "curl/8.5.0", "WorkBuddy 2.0", null);

        assertThat(registry.resolve("svc-1", "10.0.0.1", "curl/8.5.0").app()).isEqualTo("WorkBuddy 2.0");
    }

    @Test
    @DisplayName("a handshake names the application together with its version")
    void handshakeKeepsNameAndVersionSeparately() {
        registry.remember("svc-1", "10.0.0.1", "curl/8.5.0", "Claude Code", "2.1.7");

        assertThat(registry.resolve("svc-1", "10.0.0.1", "curl/8.5.0"))
            .isEqualTo(new McpClientRegistry.ClientInfo("Claude Code", "2.1.7"));
        assertThat(registry.resolve("svc-1", "10.0.0.1", "curl/8.5.0").app()).isEqualTo("Claude Code");
        assertThat(registry.resolve("svc-1", "10.0.0.1", "curl/8.5.0").version()).isEqualTo("2.1.7");
    }

    @Test
    @DisplayName("a handshake naming no application leaves the user agent as the answer")
    void blankClientInfoFallsBackToUserAgent() {
        registry.remember("svc-1", "10.0.0.1", "cursor/1.2.0", "  ", null);

        assertThat(registry.resolve("svc-1", "10.0.0.1", "cursor/1.2.0").app()).isEqualTo("cursor/1.2.0");
        assertThat(registry.resolve("svc-1", "10.0.0.1", "cursor/1.2.0").version()).isNull();
    }

    @Test
    @DisplayName("a handshake whose application name is all NUL characters leaves the user agent as the answer")
    void nulOnlyClientInfoFallsBackToUserAgent() {
        registry.remember("svc-1", "10.0.0.1", "cursor/1.2.0", "\0\0", null);

        assertThat(registry.resolve("svc-1", "10.0.0.1", "cursor/1.2.0").app()).isEqualTo("cursor/1.2.0");
    }

    @Test
    @DisplayName("without a handshake the truncated user agent identifies the call")
    void userAgentAloneIdentifiesTheCall() {
        String longAgent = "u".repeat(200);

        assertThat(registry.resolve("svc-1", "10.0.0.1", longAgent).app()).hasSize(128);
    }

    @Test
    @DisplayName("a blank user agent without a handshake identifies no application")
    void noHeadersIdentifyNoApplication() {
        assertThat(registry.resolve("svc-1", "10.0.0.1", null).app()).isNull();
        assertThat(registry.resolve("svc-1", "10.0.0.1", "   ").app()).isNull();
        assertThat(registry.resolve("svc-1", "10.0.0.1", "\0\0").app()).isNull();
    }

    @Test
    @DisplayName("another service, address, or user agent is not the remembered caller")
    void identityIsKeyed() {
        registry.remember("svc-1", "10.0.0.1", "cursor/1.2.0", "WorkBuddy", null);

        assertThat(registry.resolve("svc-2", "10.0.0.1", "cursor/1.2.0").app()).isEqualTo("cursor/1.2.0");
        assertThat(registry.resolve("svc-1", "10.0.0.2", "cursor/1.2.0").app()).isEqualTo("cursor/1.2.0");
        assertThat(registry.resolve("svc-1", "10.0.0.1", "vscode/1.90").app()).isEqualTo("vscode/1.90");
    }

    @Test
    @DisplayName("a later handshake replaces the remembered application")
    void laterHandshakeReplacesApplication() {
        registry.remember("svc-1", "10.0.0.1", "cursor/1.2.0", "Cursor", null);
        registry.remember("svc-1", "10.0.0.1", "cursor/1.2.0", "Claude Code", null);

        assertThat(registry.resolve("svc-1", "10.0.0.1", "cursor/1.2.0").app()).isEqualTo("Claude Code");
    }

    @Test
    @DisplayName("the remembered name never exceeds the stored column width")
    void appNameIsTruncated() {
        registry.remember("svc-1", "10.0.0.1", "cursor/1.2.0", "n".repeat(200), null);

        assertThat(registry.resolve("svc-1", "10.0.0.1", "cursor/1.2.0").app()).hasSize(128);
    }

    @Test
    @DisplayName("the remembered version is trimmed and capped at the column width")
    void versionIsTrimmedAndCapped() {
        registry.remember("svc-1", "10.0.0.1", "cursor/1.2.0", "Claude Code", "  " + "v".repeat(80) + "  ");

        assertThat(registry.resolve("svc-1", "10.0.0.1", "cursor/1.2.0").version()).isEqualTo("v".repeat(64));
    }
}
