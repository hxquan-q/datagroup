package com.dati.system.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.mcp.domain.model.McpServiceStatus;
import com.dati.mcp.repository.dao.McpServiceDAO;
import jakarta.annotation.PreDestroy;
import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.classic.methods.HttpPost;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpResponse;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.io.entity.StringEntity;
import org.apache.hc.core5.io.CloseMode;
import org.apache.hc.core5.util.Timeout;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Service
public class McpConnectivityProbe {
    public enum Failure { NOT_CONFIGURED, ADDRESS_BLOCKED, TIMEOUT, CONNECTION_FAILED, BUSY }
    public record Result(boolean reachable, Integer status, Long latencyMs, Failure failure) {}

    private static final Timeout TIMEOUT = Timeout.ofSeconds(3);
    private static final Set<String> CLOUD_SERVICE_ADDRESSES = Set.of(
            "168.63.129.16", "fd00:ec2:0:0:0:0:0:254", "fd20:ce:0:0:0:0:0:254");
    private final NetworkAccessService settings;
    private final McpServiceDAO mcpServiceDAO;
    private final Semaphore concurrentProbes = new Semaphore(4);
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    public McpConnectivityProbe(NetworkAccessService settings, McpServiceDAO mcpServiceDAO) {
        this.settings = settings;
        this.mcpServiceDAO = mcpServiceDAO;
    }

    @PreDestroy
    void stop() {
        executor.shutdownNow();
    }

    public Result check(String code) {
        if (!code.matches("[a-z0-9_-]{1,64}")) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, "service_code");
        }
        mcpServiceDAO.findByCode(code).filter(service -> service.getStatus() == McpServiceStatus.PUBLISHED)
                .orElseThrow(() -> new DatiException(ErrorCode.MS_SERVICE_NOT_FOUND, code));
        String base = settings.publicBaseUrl();
        if (base == null) {
            return new Result(false, null, null, Failure.NOT_CONFIGURED);
        }
        URI target = URI.create(base + "/" + code + "/mcp");
        HttpPost request = new HttpPost(target);
        request.setEntity(new StringEntity("""
                {"jsonrpc":"2.0","id":1,"method":"initialize","params":{
                  "protocolVersion":"2025-11-25","capabilities":{},
                  "clientInfo":{"name":"xiaoai-connectivity-check","version":"1"}
                }}""", ContentType.APPLICATION_JSON));
        long started = System.nanoTime();
        var work = executor.submit(() -> {
            if (!concurrentProbes.tryAcquire()) {
                return new Result(false, null, null, Failure.BUSY);
            }
            try {
                InetAddress[] addresses = InetAddress.getAllByName(target.getHost());
                if (addresses.length == 0 || Arrays.stream(addresses).anyMatch(address -> !isAllowedProbeAddress(address))) {
                    return failed(started, Failure.ADDRESS_BLOCKED);
                }
                return new Result(true, send(request, target.getHost(), addresses), elapsed(started), null);
            } catch (IOException e) {
                return failed(started, Failure.CONNECTION_FAILED);
            } finally {
                concurrentProbes.release();
            }
        });
        try {
            return work.get(TIMEOUT.toMilliseconds(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            return failed(started, Failure.TIMEOUT);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return failed(started, Failure.CONNECTION_FAILED);
        } catch (ExecutionException e) {
            return failed(started, Failure.CONNECTION_FAILED);
        } finally {
            request.cancel();
            work.cancel(true);
        }
    }

    private static int send(HttpPost request, String host, InetAddress[] addresses) throws IOException {
        var dns = new DnsResolver() {
            @Override
            public InetAddress[] resolve(String requestedHost) throws UnknownHostException {
                if (!requestedHost.equalsIgnoreCase(host)) {
                    throw new UnknownHostException(requestedHost);
                }
                return addresses.clone();
            }

            @Override
            public String resolveCanonicalHostname(String requestedHost) {
                return requestedHost;
            }
        };
        var manager = PoolingHttpClientConnectionManagerBuilder.create()
                .setDnsResolver(dns)
                .setDefaultConnectionConfig(ConnectionConfig.custom()
                        .setConnectTimeout(TIMEOUT).setSocketTimeout(TIMEOUT).build())
                .build();
        try (var client = HttpClients.custom().setConnectionManager(manager)
                .disableRedirectHandling().disableAutomaticRetries().disableCookieManagement().build()) {
            var response = CloseableHttpResponse.adapt(client.executeOpen(null, request, null));
            try {
                return response.getCode();
            } finally {
                response.close(CloseMode.IMMEDIATE);
            }
        }
    }

    static boolean isAllowedProbeAddress(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isLinkLocalAddress() || address.isMulticastAddress()
                || CLOUD_SERVICE_ADDRESSES.contains(address.getHostAddress())) {
            return false;
        }
        if (address.isLoopbackAddress()) {
            return true;
        }
        byte[] bytes = address.getAddress();
        int a = Byte.toUnsignedInt(bytes[0]);
        int b = Byte.toUnsignedInt(bytes[1]);
        int c = Byte.toUnsignedInt(bytes[2]);
        if (bytes.length == 4) {
            return a > 0 && a < 224 && !(a == 100 && b >= 64 && b <= 127)
                    && !(a == 192 && ((b == 0 && (c == 0 || c == 2)) || (b == 88 && c == 99)))
                    && !(a == 198 && (b == 18 || b == 19 || (b == 51 && c == 100)))
                    && !(a == 203 && b == 0 && c == 113);
        }
        return (a & 0xfe) == 0xfc || (a & 0xe0) == 0x20
                && !(a == 0x20 && (b == 0x02 || (b == 0x01 && (c <= 1 || (c == 0x0d && bytes[3] == (byte) 0xb8)))))
                && !(a == 0x3f && b == 0xff);
    }

    private static Result failed(long started, Failure failure) {
        return new Result(false, null, elapsed(started), failure);
    }

    private static long elapsed(long started) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
    }
}
