package com.dati.mcp.server.endpoint;

import com.dati.base.ClientAddressResolver;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * MCP endpoint HTTP adapter. Only maps HTTP concerns (routing, headers, response
 * envelope); authentication by service access key and all protocol logic live in
 * {@link McpEndpointService}. Responses are MCP protocol types serialized by the SDK
 * camelCase mapper via {@code McpProtocolMessageConverter}.
 * <p>
 * Responses are always {@code application/json}: the endpoint never streams, and the
 * request {@code Accept} header is not validated, so the response content type is
 * preset instead of being negotiated from it. A missing body still reaches the service,
 * so requests without a valid key are answered with 401 before the body is parsed.
 */
@RestController
public class McpEndpointController {

    private static final String BEARER_CHALLENGE = "Bearer";

    private final McpEndpointService endpointService;
    private final ClientAddressResolver clientAddressResolver;

    public McpEndpointController(McpEndpointService endpointService,
                                 ClientAddressResolver clientAddressResolver) {
        this.endpointService = endpointService;
        this.clientAddressResolver = clientAddressResolver;
    }

    @PostMapping("/{code}/mcp")
    public ResponseEntity<Object> handle(@PathVariable String code, HttpServletRequest request,
                                         @RequestBody(required = false) String body) {
        ClientAddressResolver.ClientAddress address = clientAddressResolver.resolve(request);
        McpEndpointService.McpEndpointResult result = endpointService.handle(new McpEndpointService.McpHttpRequest(
            code, body, request.getHeader(HttpHeaders.AUTHORIZATION), request.getHeader("Origin"),
            request.getHeader("MCP-Protocol-Version"), address.clientIp(), address.peerIp(),
            request.getHeader(HttpHeaders.USER_AGENT)));
        ResponseEntity.BodyBuilder response = ResponseEntity.status(result.status())
            .contentType(MediaType.APPLICATION_JSON);
        if (result.status() == HttpStatus.UNAUTHORIZED) {
            response.header(HttpHeaders.WWW_AUTHENTICATE, BEARER_CHALLENGE);
        }
        return response.body(result.body());
    }
}
