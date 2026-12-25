package com.dati.base;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("ClientAddressResolver tests")
class ClientAddressResolverTest {

    @Test
    @DisplayName("uses the peer address when no trusted proxy is configured and ignores X-Forwarded-For")
    void noTrustedProxyIgnoresForwardedFor() {
        ClientAddressResolver.ClientAddress address = resolver("")
            .resolve(request("192.0.2.10", "203.0.113.7"));

        assertThat(address.clientIp()).isEqualTo("192.0.2.10");
        assertThat(address.peerIp()).isEqualTo("192.0.2.10");
    }

    @Test
    @DisplayName("uses the peer address when the connection does not come from a listed proxy")
    void directConnectionOutsideTrustedProxiesIgnoresForwardedFor() {
        ClientAddressResolver.ClientAddress address = resolver("10.0.0.0/8")
            .resolve(request("192.0.2.10", "10.1.1.1"));

        assertThat(address.clientIp()).isEqualTo("192.0.2.10");
        assertThat(address.peerIp()).isEqualTo("192.0.2.10");
    }

    @Test
    @DisplayName("takes the forwarded client address when the connection comes from a trusted proxy")
    void singleTrustedProxyResolvesForwardedClient() {
        ClientAddressResolver.ClientAddress address = resolver("10.0.0.0/8")
            .resolve(request("10.0.0.5", "203.0.113.7"));

        assertThat(address.clientIp()).isEqualTo("203.0.113.7");
        assertThat(address.peerIp()).isEqualTo("10.0.0.5");
    }

    @Test
    @DisplayName("skips trusted proxies from the right of a multi-hop chain")
    void multiHopTrustedProxiesResolveRightmostUntrustedHop() {
        ClientAddressResolver.ClientAddress address = resolver("10.0.0.0/8")
            .resolve(request("10.0.0.5", "203.0.113.7, 10.0.0.6"));

        assertThat(address.clientIp()).isEqualTo("203.0.113.7");
        assertThat(address.peerIp()).isEqualTo("10.0.0.5");
    }

    @Test
    @DisplayName("ignores addresses a client prepended before the address the proxy appended")
    void forgedPrefixIsIgnored() {
        ClientAddressResolver.ClientAddress address = resolver("10.0.0.0/8")
            .resolve(request("10.0.0.5", "198.51.100.1, 203.0.113.7"));

        assertThat(address.clientIp()).isEqualTo("203.0.113.7");
        assertThat(address.peerIp()).isEqualTo("10.0.0.5");
    }

    @Test
    @DisplayName("falls back to the peer address when a forwarded entry is not an IP literal")
    void malformedForwardedValueFallsBackToPeer() {
        ClientAddressResolver.ClientAddress trailing = resolver("10.0.0.0/8")
            .resolve(request("10.0.0.5", "203.0.113.7, not-an-ip"));
        ClientAddressResolver.ClientAddress only = resolver("10.0.0.0/8")
            .resolve(request("10.0.0.5", "not-an-ip"));

        assertThat(trailing.clientIp()).isEqualTo("10.0.0.5");
        assertThat(trailing.peerIp()).isEqualTo("10.0.0.5");
        assertThat(only.clientIp()).isEqualTo("10.0.0.5");
        assertThat(only.peerIp()).isEqualTo("10.0.0.5");
    }

    @Test
    @DisplayName("combines repeated X-Forwarded-For headers before reading the chain")
    void repeatedForwardedForHeadersAreCombined() {
        ClientAddressResolver.ClientAddress address = resolver("10.0.0.0/8")
            .resolve(request("10.0.0.5", "198.51.100.1", "203.0.113.7"));

        assertThat(address.clientIp()).isEqualTo("203.0.113.7");
        assertThat(address.peerIp()).isEqualTo("10.0.0.5");
    }

    @Test
    @DisplayName("resolves IPv6 proxies and clients")
    void resolvesIpv6Addresses() {
        ClientAddressResolver.ClientAddress address = resolver("2001:db8::/64")
            .resolve(request("2001:db8::5", "2001:db8:1::7"));

        assertThat(address.clientIp()).isEqualTo("2001:db8:1::7");
        assertThat(address.peerIp()).isEqualTo("2001:db8::5");
    }

    @Test
    @DisplayName("falls back to the peer when every forwarded hop is a trusted proxy")
    void allTrustedHopsFallBackToPeer() {
        ClientAddressResolver.ClientAddress address = resolver("10.0.0.0/8")
            .resolve(request("10.0.0.5", "10.0.0.6, 10.0.0.7"));

        assertThat(address.clientIp()).isEqualTo("10.0.0.5");
        assertThat(address.peerIp()).isEqualTo("10.0.0.5");
    }

    @Test
    @DisplayName("rejects Spring's forward-header processing at startup")
    void rejectsEnabledForwardHeaderStrategy() {
        MockEnvironment environment = new MockEnvironment()
            .withProperty("server.forward-headers-strategy", "native");

        assertThatThrownBy(() -> new ClientAddressResolver(environment))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("server.forward-headers-strategy")
            .hasMessageContaining("DATI_TRUSTED_PROXIES");
    }

    @Test
    @DisplayName("accepts an explicit none forward-header strategy")
    void acceptsNoneForwardHeaderStrategy() {
        MockEnvironment environment = new MockEnvironment()
            .withProperty("server.forward-headers-strategy", "none");

        assertThat(new ClientAddressResolver(environment).resolve(request("192.0.2.10")).clientIp())
            .isEqualTo("192.0.2.10");
    }

    @Test
    @DisplayName("rejects a trusted proxy entry that is not an address or CIDR block and names the configuration")
    void rejectsInvalidTrustedProxyEntry() {
        assertThatThrownBy(() -> resolver("10.0.0.0/8, proxy.internal"))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("dati.network.trusted-proxies")
            .hasMessageContaining("DATI_TRUSTED_PROXIES")
            .hasMessageContaining("proxy.internal");
    }

    @Test
    @DisplayName("rejects an out-of-range CIDR prefix in the trusted proxy list and reports the entry")
    void rejectsOutOfRangeTrustedProxyPrefix() {
        assertThatThrownBy(() -> resolver("10.0.0.0/33"))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("dati.network.trusted-proxies")
            .hasMessageContaining("DATI_TRUSTED_PROXIES")
            .hasMessageContaining("10.0.0.0/33");
    }

    private static ClientAddressResolver resolver(String trustedProxies) {
        return new ClientAddressResolver(new MockEnvironment()
            .withProperty("dati.network.trusted-proxies", trustedProxies));
    }

    private static MockHttpServletRequest request(String remoteAddress, String... forwardedFor) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr(remoteAddress);
        for (String value : forwardedFor) {
            request.addHeader("X-Forwarded-For", value);
        }
        return request;
    }
}
