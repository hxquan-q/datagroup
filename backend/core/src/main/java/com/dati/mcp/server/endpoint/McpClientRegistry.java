package com.dati.mcp.server.endpoint;

import com.dati.common.ColumnText;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Remembers which application called a published MCP endpoint, so an invocation and a QA log row name it instead of
 * an anonymous user agent. The application name and version are only known from the {@code clientInfo} an
 * {@code initialize} handshake carries; clients that never send one are identified by their user agent.
 */
@Component
public class McpClientRegistry {

    private static final int MAX_APP_LENGTH = 128;
    private static final int MAX_VERSION_LENGTH = 64;
    private static final long MAX_ENTRIES = 2_000;
    private static final Duration ENTRY_TTL = Duration.ofHours(12);

    /** The application a call came from and the version its handshake reported; either may be unknown. */
    public record ClientInfo(String app, String version) {
    }

    private record Key(String serviceId, String clientIp, String userAgent) {
    }

    private final Cache<Key, ClientInfo> clients = Caffeine.newBuilder()
        .maximumSize(MAX_ENTRIES)
        .expireAfterAccess(ENTRY_TTL)
        .build();

    /**
     * Stores the application and version an {@code initialize} handshake reported for the caller, keyed by
     * service, caller address, and user agent. A blank application name records nothing, leaving a later call to
     * fall back to the user agent.
     */
    public void remember(String serviceId, String clientIp, String userAgent, String app, String version) {
        String name = appName(app);
        if (name == null) {
            return;
        }
        clients.put(new Key(serviceId, normalize(clientIp), normalize(userAgent)),
            new ClientInfo(name, version(version)));
    }

    /**
     * The application calling from this address with this user agent: the name and version its last handshake
     * reported, or the truncated user agent when no handshake named one. Both values are null when nothing
     * identifies the caller.
     */
    public ClientInfo resolve(String serviceId, String clientIp, String userAgent) {
        Key key = new Key(serviceId, normalize(clientIp), normalize(userAgent));
        ClientInfo remembered = clients.getIfPresent(key);
        if (remembered != null) {
            return remembered;
        }
        String normalized = normalize(userAgent);
        return new ClientInfo(normalized == null ? null : ColumnText.fit(normalized, MAX_APP_LENGTH), null);
    }

    /** The calling application's name, or the user agent when no handshake named one. */
    public String resolveApp(String serviceId, String clientIp, String userAgent) {
        return resolve(serviceId, clientIp, userAgent).app();
    }

    private static String appName(String app) {
        String normalized = normalize(app);
        return normalized == null ? null : ColumnText.fit(normalized, MAX_APP_LENGTH);
    }

    private static String version(String version) {
        String normalized = normalize(version);
        return normalized == null ? null : ColumnText.fit(normalized, MAX_VERSION_LENGTH);
    }

    private static String normalize(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.strip();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
