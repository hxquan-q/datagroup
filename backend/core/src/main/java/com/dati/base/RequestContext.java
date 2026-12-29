package com.dati.base;

import com.dati.auth.authentication.User;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

public class RequestContext {

    private static final ThreadLocal<Map<String, Object>> context = new ThreadLocal<>();

    private static final String MCP_AUTHENTICATION = "mcpAuthentication";
    private static final String CLIENT_CALL = "clientCall";

    private enum McpAuthentication {
        SERVICE_KEY, PERSONAL_OAUTH
    }

    public static Map<String, Object> getContext() {
        if (context.get() == null) {
            context.set(new HashMap<>());
        }
        return context.get();
    }

    public static void setUser(User user) {
        getContext().put("user", user);
    }

    public static User getUser() {
        return (User) getContext().get("user");
    }

    /** Returns the current user's id, or null when the call has no authenticated user. */
    public static String currentUserId() {
        User user = getUser();
        return user != null ? user.getId() : null;
    }

    /**
     * Marks the current thread as serving an MCP call authenticated by a service key. Such a call
     * identifies no user, so data restrictions and templates that depend on the caller's identity
     * refuse to run instead of evaluating without one.
     */
    public static void markServiceKeyCall() {
        getContext().put(MCP_AUTHENTICATION, McpAuthentication.SERVICE_KEY);
    }

    /** Whether the current thread serves an MCP call authenticated by a service key. */
    public static boolean isServiceKeyCall() {
        return getContext().get(MCP_AUTHENTICATION) == McpAuthentication.SERVICE_KEY;
    }

    public static void markPersonalMcpCall(User user) {
        setUser(Objects.requireNonNull(user));
        getContext().put(MCP_AUTHENTICATION, McpAuthentication.PERSONAL_OAUTH);
    }

    public static boolean isPersonalMcpCall() {
        return getContext().get(MCP_AUTHENTICATION) == McpAuthentication.PERSONAL_OAUTH;
    }

    /**
     * Identity of the caller of one request: its resolved client address, its {@code User-Agent} header, the
     * application name and version recognized for it, the published snapshot version serving the call, and the
     * direct connection peer address. Tools that record the turn or an audit entry read it from here; each
     * value is optional.
     */
    public record ClientCall(String clientIp, String userAgent, String clientApp, Integer snapshotVersion,
                             String peerIp, String clientVersion) {
    }

    public static void setClientCall(ClientCall clientCall) {
        getContext().put(CLIENT_CALL, clientCall);
    }

    /** The caller identity of the current MCP call, or null when none was recorded. */
    public static ClientCall clientCall() {
        return (ClientCall) getContext().get(CLIENT_CALL);
    }

    /** Copy of the current thread's context, for running work on another thread as the same caller. */
    public static Map<String, Object> snapshot() {
        return new HashMap<>(getContext());
    }

    /** Replaces the current thread's context with a {@link #snapshot()}. */
    public static void restore(Map<String, Object> snapshot) {
        context.set(new HashMap<>(snapshot));
    }

    /** Clears the thread-local context (must be called after request handling). */
    public static void clear() {
        context.remove();
    }

}
