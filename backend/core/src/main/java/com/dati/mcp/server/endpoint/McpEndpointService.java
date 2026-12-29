package com.dati.mcp.server.endpoint;

import com.dati.auth.authentication.User;
import com.dati.base.RequestContext;
import com.dati.common.JsonUtils;
import com.dati.mcp.domain.model.McpServiceSnapshot;
import com.dati.mcp.domain.model.McpServiceStatus;
import com.dati.mcp.domain.service.McpAccessKey;
import com.dati.mcp.domain.service.McpActiveSnapshotCache;
import com.dati.mcp.domain.service.McpIpAllowlist;
import com.dati.mcp.domain.service.McpPersonalAuthorization;
import com.dati.mcp.domain.service.McpUsageCollector;
import com.dati.mcp.domain.service.PublishedToolDispatcher;
import com.dati.mcp.repository.dao.McpServiceDAO;
import com.dati.mcp.repository.po.McpServicePO;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.spec.McpSchema;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Authenticates MCP callers and applies service status, IP, origin and protocol restrictions before dispatch
 * against the active snapshot. A service key identifies the service. Personal OAuth identifies a user whose
 * available subjects determine their view of that snapshot. Each call is authenticated independently.
 */
@Slf4j
@Service
public class McpEndpointService {

    private static final String BEARER_PREFIX = "Bearer ";

    private final McpServiceDAO mcpServiceDAO;
    private final McpActiveSnapshotCache activeSnapshotCache;
    private final McpProtocolHandler protocolHandler;
    private final McpUsageCollector usageCollector;
    private final McpClientRegistry clientRegistry;
    private final McpPersonalAuthorization personalAuthorization;
    private final PublishedToolDispatcher dispatcher;
    private final Set<String> allowedOrigins;
    private final McpJsonMapper jsonMapper = McpJsonDefaults.getMapper();

    public McpEndpointService(McpServiceDAO mcpServiceDAO,
                              McpActiveSnapshotCache activeSnapshotCache,
                              McpProtocolHandler protocolHandler,
                              McpUsageCollector usageCollector,
                              McpClientRegistry clientRegistry,
                              McpPersonalAuthorization personalAuthorization,
                              PublishedToolDispatcher dispatcher,
                              @Value("${dati.mcp.allowed-origins:}") String allowedOrigins) {
        this.mcpServiceDAO = mcpServiceDAO;
        this.activeSnapshotCache = activeSnapshotCache;
        this.protocolHandler = protocolHandler;
        this.usageCollector = usageCollector;
        this.clientRegistry = clientRegistry;
        this.personalAuthorization = personalAuthorization;
        this.dispatcher = dispatcher;
        this.allowedOrigins = Arrays.stream(allowedOrigins.split(","))
            .map(String::trim)
            .filter(s -> !s.isEmpty())
            .collect(Collectors.toSet());
    }

    public record McpEndpointResult(HttpStatus status, Object body) {
    }

    /**
     * One HTTP call to a published endpoint.
     *
     * @param clientIp  the caller address resolved by {@code ClientAddressResolver}, checked against the allowlist
     * @param peerIp    the direct connection peer address, recorded next to the client address
     * @param userAgent the {@code User-Agent} header, which identifies the caller's application
     */
    public record McpHttpRequest(String code, String body, String authorization, String origin,
                                 String protocolVersion, String clientIp, String peerIp,
                                 String userAgent) {
    }

    public McpEndpointResult handle(McpHttpRequest request) {
        McpServicePO service = mcpServiceDAO.findByCode(request.code()).orElse(null);
        if (service == null || !McpAccessKey.matches(service, bearerToken(request.authorization()))) {
            return new McpEndpointResult(HttpStatus.UNAUTHORIZED,
                errorEnvelope(request.body(), McpSchema.ErrorCodes.INTERNAL_ERROR, "Missing or invalid service access key"));
        }
        return handleAuthorized(request, service, false, RequestContext::markServiceKeyCall);
    }

    public McpEndpointResult handlePersonal(McpHttpRequest request, boolean streamRequest) {
        String token = bearerToken(request.authorization());
        McpServicePO service = token == null || token.isEmpty() ? null
            : mcpServiceDAO.findByCode(request.code()).orElse(null);
        if (service != null) {
            Optional<User> authorized = personalAuthorization.authenticate(token, service.getId());
            if (authorized.isPresent()) {
                User user = authorized.get();
                return handleAuthorized(request, service, streamRequest, () -> RequestContext.markPersonalMcpCall(user));
            }
        }
        return new McpEndpointResult(HttpStatus.UNAUTHORIZED,
            errorEnvelope(request.body(), McpSchema.ErrorCodes.INTERNAL_ERROR, "Missing or invalid personal access token"));
    }

    public Optional<String> personalPublicOrigin() {
        return personalAuthorization.publicOrigin();
    }

    private McpEndpointResult handleAuthorized(McpHttpRequest request, McpServicePO service, boolean streamRequest,
                                                Runnable bindCaller) {
        String body = request.body();
        if (service.getStatus() == McpServiceStatus.DRAFT) {
            return new McpEndpointResult(HttpStatus.NOT_FOUND, null);
        }
        if (service.getStatus() == McpServiceStatus.DISABLED) {
            return new McpEndpointResult(HttpStatus.SERVICE_UNAVAILABLE,
                errorEnvelope(body, McpSchema.ErrorCodes.INTERNAL_ERROR, "Service is disabled"));
        }
        if (!McpIpAllowlist.allows(McpIpAllowlist.entries(service.getIpAllowlist()), request.clientIp())) {
            return new McpEndpointResult(HttpStatus.FORBIDDEN,
                errorEnvelope(body, McpSchema.ErrorCodes.INTERNAL_ERROR, "Client address is not allowed"));
        }
        String origin = request.origin();
        if (origin != null && !origin.isBlank() && !isTrustedOrigin(origin)) {
            return new McpEndpointResult(HttpStatus.FORBIDDEN,
                errorEnvelope(body, McpSchema.ErrorCodes.INVALID_REQUEST, "Origin is not allowed"));
        }
        boolean checkVersion = streamRequest ? request.protocolVersion() != null
            : !McpSchema.METHOD_INITIALIZE.equals(parseMethod(body));
        if (checkVersion && !McpProtocolHandler.PROTOCOL_VERSION.equals(request.protocolVersion())) {
            return new McpEndpointResult(HttpStatus.BAD_REQUEST,
                errorEnvelope(body, McpSchema.ErrorCodes.INVALID_REQUEST,
                    "Missing or unsupported MCP-Protocol-Version header; expected " + McpProtocolHandler.PROTOCOL_VERSION));
        }
        McpServiceSnapshot.SnapshotContent content = activeSnapshotCache.get(service.getId(), service.getActiveVersionId());
        if (content == null) {
            return new McpEndpointResult(HttpStatus.INTERNAL_SERVER_ERROR, null);
        }
        bindCaller.run();
        try {
            if (RequestContext.isPersonalMcpCall()) {
                var visible = dispatcher.visibleScopes(service.getId(), content);
                if (visible.subjects().isEmpty()) {
                    return new McpEndpointResult(HttpStatus.FORBIDDEN,
                        errorEnvelope(body, McpSchema.ErrorCodes.INVALID_REQUEST, "No accessible subjects in this service"));
                }
                if (streamRequest) {
                    return new McpEndpointResult(HttpStatus.METHOD_NOT_ALLOWED, null);
                }
                return dispatch(request, service, req -> protocolHandler.handle(service, content, req, () -> visible));
            }
            return dispatch(request, service, req -> protocolHandler.handle(service, content, req));
        } finally {
            RequestContext.clear();
        }
    }

    private McpEndpointResult dispatch(McpHttpRequest request, McpServicePO service,
                                        Function<McpSchema.JSONRPCRequest, McpSchema.JSONRPCResponse> respond) {
        String body = request.body();
        try {
            McpSchema.JSONRPCMessage message = McpSchema.deserializeJsonRpcMessage(jsonMapper, body);
            if (message instanceof McpSchema.JSONRPCRequest req) {
                long startTime = System.currentTimeMillis();
                User user = RequestContext.isPersonalMcpCall() ? RequestContext.getUser() : null;
                String clientScope = user == null ? service.getId() : "personal/" + service.getId() + "/" + user.getId();
                McpClientRegistry.ClientInfo client = rememberClient(clientScope, req, request);
                RequestContext.setClientCall(
                    new RequestContext.ClientCall(request.clientIp(), request.userAgent(), client.app(),
                        service.getActiveVersionNumber(), request.peerIp(), client.version()));
                McpSchema.JSONRPCResponse resp = respond.apply(req);
                long duration = System.currentTimeMillis() - startTime;
                recordUsage(service.getId(), req, resp, duration, request.clientIp(), request.peerIp(),
                    client.app(), client.version(), user);
                return new McpEndpointResult(HttpStatus.OK, resp);
            }
            // notifications: accept without response (2025-11-25 allows; we have none to handle)
            return new McpEndpointResult(HttpStatus.ACCEPTED, null);
        } catch (Exception e) {
            log.warn("Invalid MCP message from {}: {}", request.code(), e.getMessage());
            return new McpEndpointResult(HttpStatus.BAD_REQUEST,
                errorEnvelope(body, McpSchema.ErrorCodes.PARSE_ERROR, "Parse error: " + e.getMessage()));
        }
    }

    private static String bearerToken(String authorization) {
        if (authorization == null
            || !authorization.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
            return null;
        }
        return authorization.substring(BEARER_PREFIX.length()).trim();
    }

    /**
     * Records the application and version of an {@code initialize} handshake and returns the application this call
     * comes from: the last handshake reported for the caller, or its user agent. Any other method keeps using what
     * the registry already remembers.
     */
    private McpClientRegistry.ClientInfo rememberClient(String clientScope, McpSchema.JSONRPCRequest req,
                                                       McpHttpRequest request) {
        if (McpSchema.METHOD_INITIALIZE.equals(req.method())) {
            McpClientRegistry.ClientInfo info = clientInfo(req);
            if (info != null) {
                clientRegistry.remember(clientScope, request.clientIp(), request.userAgent(), info.app(), info.version());
            }
        }
        return clientRegistry.resolve(clientScope, request.clientIp(), request.userAgent());
    }

    /** The {@code clientInfo} of an initialize request; null when the request names none. */
    private McpClientRegistry.ClientInfo clientInfo(McpSchema.JSONRPCRequest req) {
        try {
            var initReq = jsonMapper.convertValue(req.params(), McpSchema.InitializeRequest.class);
            var info = initReq == null ? null : initReq.clientInfo();
            return info == null ? null : new McpClientRegistry.ClientInfo(info.name(), info.version());
        } catch (Exception e) {
            return null;
        }
    }

    private void recordUsage(String serviceId, McpSchema.JSONRPCRequest req, McpSchema.JSONRPCResponse resp,
                             long durationMs, String clientIp, String peerIp, String clientApp,
                             String clientVersion, User user) {
        if (usageCollector == null || serviceId == null || req == null) {
            return;
        }
        String method = req.method();
        // Only execution-type requests count as usage: protocol handshakes and metadata queries
        // (initialize, tools/list, resources/list, ping, ...) would pollute the statistics.
        if (!McpSchema.METHOD_TOOLS_CALL.equals(method) && !McpSchema.METHOD_PROMPT_GET.equals(method)) {
            return;
        }
        String toolName = extractToolName(req);
        boolean success = true;
        String errorMessage = null;

        if (resp != null && resp.error() != null) {
            success = false;
            errorMessage = resp.error().message();
        } else if (resp != null && resp.result() instanceof McpSchema.CallToolResult callResult) {
            if (Boolean.TRUE.equals(callResult.isError())) {
                success = false;
                if (callResult.content() != null && !callResult.content().isEmpty()) {
                    Object first = callResult.content().getFirst();
                    if (first instanceof McpSchema.TextContent textContent) {
                        errorMessage = textContent.text();
                    } else {
                        errorMessage = String.valueOf(first);
                    }
                } else {
                    errorMessage = "Tool error";
                }
            }
        }

        String requestParams = extractArgumentsJson(req);
        String executedSql = null;
        String metricCode = extractMetricCode(req);
        Integer rowCount = null;
        if (resp != null && resp.result() instanceof McpSchema.CallToolResult callResult
            && !Boolean.TRUE.equals(callResult.isError()) && callResult.structuredContent() instanceof Map<?, ?> structuredMap) {
            executedSql = extractEvidenceSql((Map<String, Object>) structuredMap);
            rowCount = extractEvidenceRowCount((Map<String, Object>) structuredMap);
        }

        usageCollector.record(serviceId, method, toolName, user == null ? null : user.getId(),
            user == null ? null : user.getName(), clientIp, peerIp, clientApp, clientVersion,
            success, durationMs, errorMessage, requestParams, executedSql, metricCode, rowCount);
    }


    private String extractArgumentsJson(McpSchema.JSONRPCRequest req) {
        try {
            if (!McpSchema.METHOD_TOOLS_CALL.equals(req.method())) {
                return null;
            }
            var callReq = jsonMapper.convertValue(req.params(), McpSchema.CallToolRequest.class);
            if (callReq == null || callReq.arguments() == null || callReq.arguments().isEmpty()) {
                return null;
            }
            return jsonMapper.writeValueAsString(callReq.arguments());
        } catch (Exception e) {
            return null;
        }
    }

    private String extractMetricCode(McpSchema.JSONRPCRequest req) {
        try {
            if (!McpSchema.METHOD_TOOLS_CALL.equals(req.method())) {
                return null;
            }
            var callReq = jsonMapper.convertValue(req.params(), McpSchema.CallToolRequest.class);
            if (callReq == null || callReq.arguments() == null) {
                return null;
            }
            Object metric = callReq.arguments().get("metric");
            return metric instanceof String text && !text.isBlank() ? text : null;
        } catch (Exception e) {
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private String extractEvidenceSql(Map<String, Object> structured) {
        Object sql = structured.get("executed_sql");
        if (sql instanceof String text) {
            return text;
        }
        Object execution = structured.get("execution");
        if (execution instanceof Map<?, ?> executionMap) {
            Object nested = ((Map<String, Object>) executionMap).get("executed_sql");
            return nested instanceof String text ? text : null;
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private Integer extractEvidenceRowCount(Map<String, Object> structured) {
        Object execution = structured.containsKey("execution") ? structured.get("execution") : structured;
        if (!(execution instanceof Map<?, ?> executionMap)) {
            return null;
        }
        Object results = ((Map<String, Object>) executionMap).get("results");
        if (!(results instanceof List<?> rows)) {
            return null;
        }
        int total = 0;
        boolean counted = false;
        for (Object item : rows) {
            if (item instanceof Map<?, ?> itemMap) {
                Object count = ((Map<String, Object>) itemMap).get("row_count");
                if (!(count instanceof Number)) {
                    count = ((Map<String, Object>) itemMap).get("returned_rows");
                }
                if (count instanceof Number number) {
                    total += number.intValue();
                    counted = true;
                } else {
                    Object rowsData = ((Map<String, Object>) itemMap).get("rows");
                    if (rowsData instanceof List<?> rowList) {
                        total += rowList.size();
                        counted = true;
                    }
                }
            }
        }
        return counted ? total : null;
    }

    private String extractToolName(McpSchema.JSONRPCRequest req) {
        try {
            if (McpSchema.METHOD_TOOLS_CALL.equals(req.method())) {
                var callReq = jsonMapper.convertValue(req.params(), McpSchema.CallToolRequest.class);
                return callReq != null ? callReq.name() : null;
            } else if (McpSchema.METHOD_PROMPT_GET.equals(req.method())) {
                var promptReq = jsonMapper.convertValue(req.params(), McpSchema.GetPromptRequest.class);
                return promptReq != null ? promptReq.name() : null;
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    /**
     * DNS rebinding protection (MCP 2025-11-25 security best practices):
     * loopback origins are always trusted (browser-based MCP clients run locally);
     * additional origins must be whitelisted via {@code dati.mcp.allowed-origins}
     * (comma-separated full origins, e.g. https://dati.example.com) for remote
     * deployments. Requests without an Origin header are not checked.
     */
    private boolean isTrustedOrigin(String origin) {
        String normalized = origin.endsWith("/") ? origin.substring(0, origin.length() - 1) : origin;
        if (allowedOrigins.contains(normalized)) {
            return true;
        }
        try {
            String host = new java.net.URI(origin).getHost();
            return host != null
                && (host.equals("localhost") || host.equals("127.0.0.1")
                    || host.equals("[::1]") || host.equals("::1"));
        } catch (Exception e) {
            return false;
        }
    }

    private String parseMethod(String body) {
        try {
            return JsonUtils.parseJson(body).path("method").asText(null);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * JSON-RPC error envelope, echoing the request id when parseable. The SDK's
     * {@link McpSchema.JSONRPCResponse} rejects null ids, so unparseable bodies
     * (e.g. malformed JSON) fall back to the minimal JSON-RPC 2.0 envelope.
     */
    private Object errorEnvelope(String body, int code, String message) {
        Object id = parseId(body);
        McpSchema.JSONRPCResponse.JSONRPCError error =
            new McpSchema.JSONRPCResponse.JSONRPCError(code, message);
        return id != null
            ? McpSchema.JSONRPCResponse.error(id, error)
            : Map.of("jsonrpc", McpSchema.JSONRPC_VERSION, "error", error);
    }

    private Object parseId(String body) {
        try {
            var idNode = JsonUtils.parseJson(body).get("id");
            if (idNode == null || idNode.isNull() || idNode.isMissingNode()) {
                return null;
            }
            return idNode.isIntegralNumber() ? idNode.asLong() : idNode.asText();
        } catch (Exception e) {
            return null;
        }
    }

}
