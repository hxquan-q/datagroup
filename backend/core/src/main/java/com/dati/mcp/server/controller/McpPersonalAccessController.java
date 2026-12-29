package com.dati.mcp.server.controller;

import com.dati.config.Interceptor.OpenToUsers;
import com.dati.mcp.domain.service.McpPersonalAccessService;
import com.dati.mcp.domain.service.McpPersonalAccessService.PersonalAccess;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1/mcp-services/{id}/personal")
public class McpPersonalAccessController {
    private final McpPersonalAccessService access;

    public McpPersonalAccessController(McpPersonalAccessService access) {
        this.access = access;
    }

    @OpenToUsers
    @GetMapping
    public PersonalAccess getPersonalMcpAccess(@PathVariable String id) {
        return access.get(id);
    }

    @OpenToUsers
    @DeleteMapping("/connections/{connectionId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revokePersonalMcpConnection(@PathVariable String id, @PathVariable String connectionId) {
        access.revoke(id, connectionId);
    }
}
