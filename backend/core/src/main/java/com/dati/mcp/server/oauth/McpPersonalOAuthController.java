package com.dati.mcp.server.oauth;

import com.dati.mcp.domain.service.McpPersonalOrigin;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.savedrequest.HttpSessionRequestCache;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.util.HtmlUtils;

import java.util.List;
import java.util.Map;

@Controller
@Hidden
class McpPersonalOAuthController {
    static final String LOGIN = "/oauth2/personal/login";
    static final String RESOURCE_METADATA = "/.well-known/oauth-protected-resource/personal/{code}/mcp";

    private final McpPersonalOrigin origin;
    private final McpPersonalClients clients;
    private final HttpSessionRequestCache requestCache;

    McpPersonalOAuthController(McpPersonalOrigin origin, McpPersonalClients clients, HttpSessionRequestCache requestCache) {
        this.origin = origin;
        this.clients = clients;
        this.requestCache = requestCache;
    }

    @GetMapping(value = RESOURCE_METADATA, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Map<String, Object>> resourceMetadata(@PathVariable String code) {
        return clients.published(code).map(service -> ResponseEntity.ok().body(Map.<String, Object>of(
            "resource", origin.resource(service.getCode()),
            "authorization_servers", List.of(origin.publicOrigin().orElseThrow()),
            "scopes_supported", List.of(McpPersonalClients.SCOPE),
            "bearer_methods_supported", List.of("header")
        ))).orElseGet(() -> ResponseEntity.notFound().build());
    }

    @GetMapping(value = LOGIN, produces = MediaType.TEXT_HTML_VALUE)
    ResponseEntity<String> login(HttpServletRequest request, HttpServletResponse response) {
        var saved = requestCache.getRequest(request, response);
        String[] clientIds = saved == null ? null : saved.getParameterValues("client_id");
        var client = clientIds != null && clientIds.length == 1 ? clients.findByClientId(clientIds[0]) : null;
        var service = client == null ? null : clients.published(client).orElse(null);
        if (service == null) {
            return ResponseEntity.badRequest().body("请从桌面客户端重新发起授权。");
        }

        String formId = McpPersonalOAuthLoginFlow.start(request, saved);
        CsrfToken csrf = (CsrfToken) request.getAttribute(CsrfToken.class.getName());
        String error = request.getParameter("error") == null ? "" :
            "<p role=\"alert\">登录失败。请检查账号和密码，或在平台完成密码修改后再试。</p>";
        String html = """
            <!doctype html>
            <html lang="zh-CN">
            <head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
            <title>授权个人 MCP</title></head>
            <body><main>
            <h1>授权 %s 连接 %s</h1>
            %s
            <form method="post" action="%s">
            <input type="hidden" name="%s" value="%s">
            <input type="hidden" name="%s" value="%s">
            <p><label>平台账号 <input name="username" autocomplete="username" required maxlength="64"></label></p>
            <p><label>密码 <input type="password" name="password" autocomplete="current-password" required></label></p>
            <button type="submit">登录并授权</button>
            </form></main></body></html>
            """.formatted(HtmlUtils.htmlEscape(client.getClientName()), HtmlUtils.htmlEscape(service.getName()), error,
                LOGIN, HtmlUtils.htmlEscape(csrf.getParameterName()), HtmlUtils.htmlEscape(csrf.getToken()),
                McpPersonalOAuthLoginFlow.FORM_ID, formId);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .contentType(new MediaType("text", "html", java.nio.charset.StandardCharsets.UTF_8)).body(html);
    }
}
