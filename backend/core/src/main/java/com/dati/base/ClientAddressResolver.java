package com.dati.base;

import com.dati.base.exception.DatiException;
import com.dati.mcp.domain.service.McpIpAllowlist;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;

/**
 * Resolves the client address of an HTTP request and the address of the connection peer.
 * <p>
 * {@code X-Forwarded-For} is honored only when the connection peer is listed in
 * {@code dati.network.trusted-proxies}: the chain is read from right to left and the first address that is not a
 * listed proxy is the client. Without a trusted peer, or with a malformed chain, the peer address is used. An
 * invalid configured proxy list fails startup. Spring's own forward-header handling is rejected at startup because
 * it rewrites the request's remote address and hides the connection peer.
 */
public class ClientAddressResolver {

    private static final String FORWARD_HEADERS_PROPERTY = "server.forward-headers-strategy";
    private static final String TRUSTED_PROXIES_PROPERTY = "dati.network.trusted-proxies";
    private static final String TRUSTED_PROXIES_ENV = "DATI_TRUSTED_PROXIES";
    private static final String FORWARDED_FOR = "X-Forwarded-For";

    public record ClientAddress(String clientIp, String peerIp) {
    }

    private final List<String> trustedProxies;

    @Autowired
    public ClientAddressResolver(Environment environment) {
        rejectForwardHeaderProcessing(environment);
        this.trustedProxies = parse(environment.getProperty(TRUSTED_PROXIES_PROPERTY, ""));
    }

    /**
     * Resolves the client address of one request. The peer address is always the direct connection address; the
     * client address is the first hop from the right that is not a trusted proxy, or the peer address itself.
     */
    public ClientAddress resolve(HttpServletRequest request) {
        String peerIp = request.getRemoteAddr();
        if (trustedProxies.isEmpty() || !McpIpAllowlist.allows(trustedProxies, peerIp)) {
            return new ClientAddress(peerIp, peerIp);
        }
        String forwarded = forwardedFor(request);
        if (forwarded == null) {
            return new ClientAddress(peerIp, peerIp);
        }
        String[] hops = forwarded.split(",");
        for (int i = hops.length - 1; i >= 0; i--) {
            String hop = hops[i].strip();
            if (!McpIpAllowlist.isAddress(hop)) {
                return new ClientAddress(peerIp, peerIp);
            }
            if (!McpIpAllowlist.allows(trustedProxies, hop)) {
                return new ClientAddress(hop, peerIp);
            }
        }
        return new ClientAddress(peerIp, peerIp);
    }

    private static String forwardedFor(HttpServletRequest request) {
        Enumeration<String> headers = request.getHeaders(FORWARDED_FOR);
        List<String> values = Collections.list(headers);
        if (values.isEmpty()) {
            return null;
        }
        String combined = String.join(",", values);
        return combined.isBlank() ? null : combined;
    }

    private static List<String> parse(String configured) {
        if (configured == null || configured.isBlank()) {
            return List.of();
        }
        List<String> entries = new ArrayList<>();
        for (String entry : configured.split(",")) {
            if (entry.isBlank()) {
                continue;
            }
            String trimmed = entry.strip();
            try {
                entries.addAll(McpIpAllowlist.normalize(List.of(trimmed)));
            } catch (DatiException e) {
                throw new IllegalStateException("Invalid value for " + TRUSTED_PROXIES_PROPERTY + " ("
                    + TRUSTED_PROXIES_ENV + "): '" + trimmed
                    + "' is not an IPv4 or IPv6 address or CIDR block.", e);
            }
        }
        return entries;
    }

    private static void rejectForwardHeaderProcessing(Environment environment) {
        String strategy = environment.getProperty(FORWARD_HEADERS_PROPERTY);
        if (strategy != null && !strategy.isBlank() && !"none".equalsIgnoreCase(strategy.strip())) {
            throw new IllegalStateException(FORWARD_HEADERS_PROPERTY + " is '" + strategy
                + "'; remove SERVER_FORWARD_HEADERS_STRATEGY and list the proxies in " + TRUSTED_PROXIES_ENV + " instead.");
        }
    }
}
