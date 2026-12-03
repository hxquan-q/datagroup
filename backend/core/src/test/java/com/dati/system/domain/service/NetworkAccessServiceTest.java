package com.dati.system.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.mcp.domain.model.McpServiceStatus;
import com.dati.mcp.repository.dao.McpServiceDAO;
import com.dati.mcp.repository.po.McpServicePO;
import com.dati.system.repository.NetworkAccessSettingsDAO;
import com.dati.system.repository.NetworkAccessSettingsPO;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class NetworkAccessServiceTest {
    private final NetworkAccessSettingsDAO dao = mock(NetworkAccessSettingsDAO.class);
    private final NetworkAccessService service = new NetworkAccessService(dao, "127.0.0.1", 8085);

    @Test
    void savesAndClearsNormalizedSettings() {
        when(dao.save(any(NetworkAccessSettingsPO.class))).thenAnswer(call -> {
            NetworkAccessSettingsPO row = call.getArgument(0);
            when(dao.findById(row.getId())).thenReturn(Optional.of(row));
            return row;
        });

        service.save(" HTTPS://mcp.example.com:8443/ ", NetworkAccessService.AccessScope.PUBLIC);
        assertThat(service.get().publicBaseUrl()).isEqualTo("https://mcp.example.com:8443");
        assertThat(service.get().accessScope()).isEqualTo(NetworkAccessService.AccessScope.PUBLIC);
        assertThat(service.get().listenAddress()).isEqualTo("127.0.0.1");
        assertThat(service.get().listenPort()).isEqualTo(8085);
        service.save(null, NetworkAccessService.AccessScope.LOCAL);
        assertThat(service.publicBaseUrl()).isNull();
    }

    @Test
    void storesUnicodeHostAsAscii() {
        var row = new NetworkAccessSettingsPO();
        when(dao.findById("default")).thenReturn(Optional.of(row));
        when(dao.save(row)).thenReturn(row);

        var saved = service.save(" HTTPS://数据.例子.cn:8443/ ", NetworkAccessService.AccessScope.PUBLIC);

        assertThat(saved.publicBaseUrl()).isEqualTo("https://xn--vxup8b.xn--fsqu00a.cn:8443");
        assertThat(service.publicBaseUrl()).isEqualTo(saved.publicBaseUrl());
    }

    @Test
    void preservesPunycodeForHostsWithDeviationCharacters() {
        when(dao.save(any(NetworkAccessSettingsPO.class))).thenAnswer(call -> call.getArgument(0));

        var saved = service.save("https://xn--strae-oqa.de", NetworkAccessService.AccessScope.PUBLIC);

        assertThat(saved.publicBaseUrl()).isEqualTo("https://xn--strae-oqa.de");
    }

    @ParameterizedTest
    @ValueSource(strings = {"file:///etc", "//mcp.example.com", "https://name@mcp.example.com",
        "https://mcp.example.com/a/../", "https://mcp.example.com/%2F", "https://mcp.example.com//",
        "https://mcp.example.com/?q=1", "https://mcp.example.com/#a", "https://mcp.example.com:65536",
        "https://name@数据.例子.cn", "https://数据.例子.cn/%2F", "https://数据.例子.cn:65536",
        "https://数据%2e例子.cn", "https://数据：例子.cn", "https://straße.de", "https://βόλος.gr",
        "https://a\u200Cb.cn", "https://a\u200Db.cn"})
    void rejectsNonOriginUrls(String url) {
        assertThatThrownBy(() -> service.save(url, NetworkAccessService.AccessScope.PUBLIC))
                .isInstanceOf(DatiException.class);
    }

    @Test
    void probeRejectsMetadataAndOtherSpecialUseAddresses() throws Exception {
        for (String ip : new String[] {"169.254.0.1", "169.254.169.254", "100.64.0.1", "100.100.100.200",
                "168.63.129.16", "192.0.2.1", "0.0.0.0", "198.18.0.1", "fe80::1", "febf::1",
                "::ffff:169.254.169.254", "fd00:ec2::254", "fd20:ce::254", "2001:db8::1", "2002:7f00:1::1"}) {
            assertThat(McpConnectivityProbe.isAllowedProbeAddress(InetAddress.getByName(ip))).as(ip).isFalse();
        }
        assertThat(McpConnectivityProbe.isAllowedProbeAddress(InetAddress.getByName("8.8.8.8"))).isTrue();
        assertThat(McpConnectivityProbe.isAllowedProbeAddress(InetAddress.getByName("2606:4700::1111"))).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"127.0.0.1", "10.0.0.1", "172.16.0.1", "192.168.1.10",
            "::1", "::ffff:10.0.0.1", "fc00::1", "fd12:3456::1"})
    void probeAllowsLoopbackAndPrivateAddresses(String ip) throws Exception {
        assertThat(McpConnectivityProbe.isAllowedProbeAddress(InetAddress.getByName(ip))).as(ip).isTrue();
    }

    @Test
    void connectivityCheckRejectsConfiguredLinkLocalTarget() {
        McpServiceDAO services = mock(McpServiceDAO.class);
        McpServicePO published = new McpServicePO();
        published.setStatus(McpServiceStatus.PUBLISHED);
        when(services.findByCode("test-service")).thenReturn(Optional.of(published));
        NetworkAccessService settings = mock(NetworkAccessService.class);
        when(settings.publicBaseUrl()).thenReturn("http://169.254.169.254");
        McpConnectivityProbe probe = new McpConnectivityProbe(settings, services);
        try {
            var result = probe.check("test-service");
            assertThat(result.reachable()).isFalse();
            assertThat(result.failure()).isEqualTo(McpConnectivityProbe.Failure.ADDRESS_BLOCKED);
            assertThat(result.status()).isNull();
        } finally {
            probe.stop();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"127.0.0.1", "::1"})
    void connectivityCheckReadsStatusWithoutWaitingForBodyOrFollowingRedirects(String ip) throws Exception {
        McpServiceDAO services = mock(McpServiceDAO.class);
        McpServicePO published = new McpServicePO();
        published.setStatus(McpServiceStatus.PUBLISHED);
        when(services.findByCode("test-service")).thenReturn(Optional.of(published));
        NetworkAccessService settings = mock(NetworkAccessService.class);
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getByName(ip), 0), 0);
        String host = ip.contains(":") ? "[" + ip + "]" : ip;
        String base = "http://" + host + ":" + server.getAddress().getPort();
        when(settings.publicBaseUrl()).thenReturn(base);
        var credentials = new LinkedBlockingQueue<Optional<String>>();
        var redirectHits = new AtomicInteger();
        var finishResponse = new CountDownLatch(1);
        server.createContext("/test-service/mcp", exchange -> {
            try (exchange) {
                credentials.add(Optional.ofNullable(exchange.getRequestHeaders().getFirst("Authorization")));
                credentials.add(Optional.ofNullable(exchange.getRequestHeaders().getFirst("Cookie")));
                exchange.getResponseHeaders().set("Location", base + "/redirect");
                exchange.sendResponseHeaders(307, 0);
                finishResponse.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        server.createContext("/redirect", exchange -> {
            try (exchange) {
                redirectHits.incrementAndGet();
                exchange.sendResponseHeaders(200, -1);
            }
        });
        server.start();
        McpConnectivityProbe probe = new McpConnectivityProbe(settings, services);
        try {
            var result = probe.check("test-service");
            assertThat(result.reachable()).isTrue();
            assertThat(result.status()).isEqualTo(307);
            assertThat(result.latencyMs()).isNotNegative();
            assertThat(result.failure()).isNull();
            assertThat(credentials).containsExactly(Optional.empty(), Optional.empty());
            assertThat(redirectHits.get()).isZero();
        } finally {
            finishResponse.countDown();
            probe.stop();
            server.stop(0);
        }
    }

    @ParameterizedTest
    @CsvSource({
            "loopback_0, ::1, LOOPBACK",
            "loopback_0, 115.159.88.252, PUBLIC",
            "eth0, 2001:db8::1, PUBLIC",
            "wireless_32768, 192.168.1.43, LAN",
            "ethernet_32776, 172.22.32.1, LAN",
            "iftype53_32769, 198.18.0.1, LAN",
            "tailscale0, 100.100.1.2, LAN",
            "eth0, fd12:3456::1, LAN",
            "ethernet_32774, 169.254.125.137, LINK_LOCAL",
            "eth0, fe80::1, LINK_LOCAL",
            "docker0, 172.17.0.1, CONTAINER"
    })
    void classifiesEachInterfaceAddressByItsRange(String name, String address,
                                                  NetworkAccessService.InterfaceKind expected) throws Exception {
        assertThat(NetworkAccessService.kindOf(name, InetAddress.getByName(address))).isEqualTo(expected);
    }
}
