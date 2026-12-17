package com.dati.mcp.server.endpoint;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Remembers which application called a published MCP endpoint, so an invocation and a QA log row name it instead of
 * an anonymous user agent. The application name is only known from the {@code clientInfo} an {@code initialize}
 * handshake carries; clients that never send one are identified by their user agent.
 */
@Component
public class McpClientRegistry {

    private static final int MAX_APP_LENGTH = 128;

    private record Key(String serviceId, String clientIp, String userAgent) {
    }

    private final Cache<Key, String> apps;

    public McpClientRegistry() {
        this(2_000, Duration.ofHours(12));
    }

    McpClientRegistry(long maximumSize, Duration ttl) {
        this.apps = Caffeine.newBuilder().maximumSize(maximumSize).expireAfterAccess(ttl).build();
    }

    /**
     * Stores the application an endpoint call came from, keyed by service, caller address, and user agent. A
     * blank {@code clientInfo} — or one carrying no name — records nothing, leaving a later call to fall back to
     * the user agent.
     */
    public void remember(String serviceId, String clientIp, String userAgent, String clientInfo) {
        String app = appName(clientInfo);
        if (app == null) {
            return;
        }
        apps.put(new Key(serviceId, normalize(clientIp), normalize(userAgent)), app);
    }

    /**
     * The application calling from this address with this user agent: the last name its handshake reported, or the
     * truncated user agent when no handshake named one. Null when the user agent is blank too.
     */
    public String resolveApp(String serviceId, String clientIp, String userAgent) {
        Key key = new Key(serviceId, normalize(clientIp), normalize(userAgent));
        String remembered = apps.getIfPresent(key);
        if (remembered != null) {
            return remembered;
        }
        String normalized = normalize(userAgent);
        return normalized == null ? null : normalized.substring(0, Math.min(MAX_APP_LENGTH, normalized.length()));
    }

    /** {@code "Claude Code 1.2.3"} is the name plus version; only the name is kept. */
    private static String appName(String clientInfo) {
        String normalized = normalize(clientInfo);
        if (normalized == null) {
            return null;
        }
        int space = normalized.indexOf(' ');
        String name = space < 0 ? normalized : normalized.substring(0, space);
        return name.isEmpty() ? null : name.substring(0, Math.min(MAX_APP_LENGTH, name.length()));
    }

    private static String normalize(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.strip();
        return trimmed.isEmpty() ? null : trimmed;
    }
}