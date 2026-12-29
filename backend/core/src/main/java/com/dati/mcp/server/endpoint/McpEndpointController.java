package com.dati.mcp.server.endpoint;

import com.dati.base.ClientAddressResolver;
import com.dati.mcp.server.endpoint.McpEndpointService.McpEndpointResult;
import com.dati.mcp.server.endpoint.McpEndpointService.McpHttpRequest;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.UriUtils;

import java.nio.charset.StandardCharsets;

/**
 * MCP endpoint HTTP adapter. Only maps HTTP concerns (routing, headers, response
 * envelope); authentication and all protocol logic live in
 * {@link McpEndpointService}. Responses are MCP protocol types serialized by the SDK
 * camelCase mapper via {@code McpProtocolMessageConverter}.
 * <p>
 * Responses are always {@code application/json}: the endpoint never streams, and the
 * request {@code Accept} header is not validated, so the response content type is
 * preset instead of being negotiated from it. A missing body still reaches the service,
 * so requests without valid credentials are answered with 401 before protocol dispatch.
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
        return respond(endpointService.handle(httpRequest(code, request, body)), BEARER_CHALLENGE);
    }

    @RequestMapping(path = "/personal/{code}/mcp", method = {RequestMethod.POST, RequestMethod.GET})
    public ResponseEntity<Object> handlePersonal(@PathVariable String code, HttpServletRequest request,
                                                 @RequestBody(required = false) String body) {
        boolean streamRequest = !HttpMethod.POST.matches(request.getMethod());
        McpEndpointResult result = endpointService.handlePersonal(
            httpRequest(code, request, streamRequest ? null : body), streamRequest);
        String challenge = result.status() == HttpStatus.UNAUTHORIZED
            ? endpointService.personalPublicOrigin()
                .map(origin -> BEARER_CHALLENGE + " resource_metadata=\"" + origin
                    + "/.well-known/oauth-protected-resource/personal/"
                    + UriUtils.encodePathSegment(code, StandardCharsets.UTF_8) + "/mcp\"")
                .orElse(BEARER_CHALLENGE)
            : BEARER_CHALLENGE;
        return respond(result, challenge);
    }

    private McpHttpRequest httpRequest(String code, HttpServletRequest request, String body) {
        ClientAddressResolver.ClientAddress address = clientAddressResolver.resolve(request);
        return new McpHttpRequest(
            code, body, request.getHeader(HttpHeaders.AUTHORIZATION), request.getHeader("Origin"),
            request.getHeader("MCP-Protocol-Version"), address.clientIp(), address.peerIp(),
            request.getHeader(HttpHeaders.USER_AGENT));
    }

    private ResponseEntity<Object> respond(McpEndpointResult result, String challenge) {
        ResponseEntity.BodyBuilder response = ResponseEntity.status(result.status())
            .contentType(MediaType.APPLICATION_JSON);
        if (result.status() == HttpStatus.UNAUTHORIZED) {
            response.header(HttpHeaders.WWW_AUTHENTICATE, challenge);
        } else if (result.status() == HttpStatus.METHOD_NOT_ALLOWED) {
            response.allow(HttpMethod.POST);
        }
        return response.body(result.body());
    }
}
