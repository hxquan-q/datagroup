package com.dati.mcp.audit;

import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.base.pojo.PageReq;
import com.dati.base.pojo.PageResponse;
import com.dati.mcp.repository.dao.McpServiceDAO;
import com.dati.permission.domain.service.PermissionService;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;

@RestController
@RequestMapping("/v1/mcp-services/{id}/audit-logs")
public class McpAuditController {
    private final McpServiceDAO services;
    private final PermissionService permissions;
    private final McpAuditStore store;

    public McpAuditController(McpServiceDAO services, PermissionService permissions, McpAuditStore store) {
        this.services = services;
        this.permissions = permissions;
        this.store = store;
    }

    @GetMapping
    public PageResponse<McpAuditEvent> listMcpAuditLogs(@PathVariable String id,
            @RequestParam(name = "tool_name", required = false) String toolName,
            @RequestParam(required = false) Status status,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @Valid PageReq page) {
        var service = services.findById(id).orElseThrow(() -> new DatiException(ErrorCode.MS_SERVICE_NOT_FOUND, id));
        var user = RequestContext.getUser();
        if (user == null || (!permissions.isAdmin(user.getName()) && !user.getId().equals(service.getCreatedBy()))) {
            throw new DatiException(ErrorCode.PERMISSION_DENIED);
        }
        if (from != null && to != null && !from.isBefore(to)) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, "from must be earlier than to");
        }
        return PageResponse.of(store.list(id, toolName, status == null ? null : status.name(), from, to, page.toPageRequest()));
    }

    public enum Status { SUCCESS, ERROR }
}
