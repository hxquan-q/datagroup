package com.dati.mcp.domain.service;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

@Component
public class McpPersonalOrigin {
    private final Optional<String> origin;
    private final List<String> trustedProxies;

    public McpPersonalOrigin(
            @Value("${dati.mcp.personal.public-origin:${DATI_MCP_PERSONAL_PUBLIC_ORIGIN:}}") String configured,
            @Value("${dati.network.trusted-proxies:${DATI_TRUSTED_PROXIES:}}") String proxies) {
        this.origin = normalize(configured);
        this.trustedProxies = McpIpAllowlist.normalize(Arrays.asList(proxies.split(",")));
    }

    public Optional<String> publicOrigin() {
        return origin;
    }

    public boolean accepts(HttpServletRequest request) {
        if (origin.isEmpty()) {
            return false;
        }
        if (request.isSecure()) {
            return true;
        }
        return !trustedProxies.isEmpty()
            && McpIpAllowlist.allows(trustedProxies, request.getRemoteAddr())
            && Collections.list(request.getHeaders("X-Forwarded-Proto")).equals(List.of("https"));
    }

    public String resource(String code) {
        return origin.orElseThrow() + "/personal/" + code + "/mcp";
    }

    private static Optional<String> normalize(String configured) {
        try {
            URI uri = URI.create(configured.strip());
            int port = uri.getPort();
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getRawUserInfo() != null
                    || uri.getRawQuery() != null || uri.getRawFragment() != null || port == 0 || port > 65535
                    || !(uri.getRawPath().isEmpty() || "/".equals(uri.getRawPath()))) {
                return Optional.empty();
            }
            return Optional.of("https://" + uri.getHost().toLowerCase(Locale.ROOT)
                + (port == -1 || port == 443 ? "" : ":" + port));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
