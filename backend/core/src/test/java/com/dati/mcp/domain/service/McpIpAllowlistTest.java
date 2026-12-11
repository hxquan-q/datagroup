package com.dati.mcp.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("McpIpAllowlist tests")
class McpIpAllowlistTest {

    @Test
    @DisplayName("normalize trims entries and drops blank ones")
    void normalizeTrimsAndDropsBlanks() {
        assertThat(McpIpAllowlist.normalize(Arrays.asList(" 10.0.0.0/8 ", "", "  ", null, "2001:db8::1")))
            .containsExactly("10.0.0.0/8", "2001:db8::1");
    }

    @ParameterizedTest
    @ValueSource(strings = {"example.com", "localhost", "10.0.0.256", "10.0.0", "10.0.0.0/33", "10.0.0.0/",
        "10.0.0.0/-1", "2001:db8::/129", "fe80::1%eth0", "10.0.0.0/8/1", "*"})
    @DisplayName("normalize rejects anything that is not an IP literal or CIDR block")
    void normalizeRejectsInvalidEntries(String entry) {
        assertThatThrownBy(() -> McpIpAllowlist.normalize(List.of(entry)))
            .isInstanceOfSatisfying(DatiException.class,
                error -> assertThat(error.getCode()).isEqualTo(ErrorCode.MS_IP_ALLOWLIST_INVALID));
    }

    @Test
    @DisplayName("an empty allowlist allows every address")
    void emptyAllowsAll() {
        assertThat(McpIpAllowlist.allows(List.of(), "203.0.113.9")).isTrue();
    }

    @Test
    @DisplayName("IPv4 literals and CIDR blocks match by prefix")
    void ipv4Matching() {
        var entries = List.of("10.0.0.0/8", "192.168.1.7", "172.16.0.0/12");
        assertThat(McpIpAllowlist.allows(entries, "10.255.0.1")).isTrue();
        assertThat(McpIpAllowlist.allows(entries, "192.168.1.7")).isTrue();
        assertThat(McpIpAllowlist.allows(entries, "172.31.255.255")).isTrue();
        assertThat(McpIpAllowlist.allows(entries, "172.32.0.1")).isFalse();
        assertThat(McpIpAllowlist.allows(entries, "192.168.1.8")).isFalse();
        assertThat(McpIpAllowlist.allows(entries, "11.0.0.1")).isFalse();
        assertThat(McpIpAllowlist.allows(List.of("0.0.0.0/0"), "198.51.100.4")).isTrue();
    }

    @Test
    @DisplayName("IPv6 entries match IPv6 peers in any textual form and never IPv4 peers")
    void ipv6Matching() {
        var entries = List.of("2001:db8::/32", "::1");
        assertThat(McpIpAllowlist.allows(entries, "2001:db8:0:0:0:0:0:42")).isTrue();
        assertThat(McpIpAllowlist.allows(entries, "0:0:0:0:0:0:0:1")).isTrue();
        assertThat(McpIpAllowlist.allows(entries, "2001:db9::1")).isFalse();
        assertThat(McpIpAllowlist.allows(entries, "127.0.0.1")).isFalse();
    }

    @Test
    @DisplayName("a peer address that is not an IP literal is never allowed")
    void nonLiteralPeerRejected() {
        assertThat(McpIpAllowlist.allows(List.of("10.0.0.0/8"), "unknown")).isFalse();
    }

    @Test
    @DisplayName("stored allowlists split into one entry per line")
    void entriesSplitStoredLines() {
        assertThat(McpIpAllowlist.entries(null)).isEmpty();
        assertThat(McpIpAllowlist.entries("10.0.0.0/8\n192.168.1.7")).containsExactly("10.0.0.0/8", "192.168.1.7");
    }
}
