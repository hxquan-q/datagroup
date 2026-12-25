package com.dati.mcp.domain.service;

import com.dati.base.EncryptionUtils;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.mcp.domain.model.McpServiceAccess;
import com.dati.mcp.repository.dao.McpInvocationLogDAO;
import com.dati.mcp.repository.dao.McpServiceDAO;
import com.dati.mcp.repository.po.McpInvocationLogPO;
import com.dati.mcp.repository.po.McpServicePO;
import com.dati.permission.domain.model.AuditAction;
import com.dati.permission.domain.model.AuditTargetType;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.model.ResourceType;
import com.dati.permission.domain.service.AdminAuditService;
import com.dati.permission.domain.service.PermissionService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

/** Access key and caller restrictions of an MCP service; every operation requires EDIT on the service. */
@Service
public class McpServiceAccessService {

    static final int MIN_CALL_TIMEOUT_SECONDS = 1;
    static final int MAX_CALL_TIMEOUT_SECONDS = 600;

    private final McpServiceDAO serviceDAO;
    private final McpInvocationLogDAO invocationLogDAO;
    private final PermissionService permissionService;
    private final AdminAuditService adminAuditService;

    public McpServiceAccessService(McpServiceDAO serviceDAO, McpInvocationLogDAO invocationLogDAO,
                                   PermissionService permissionService, AdminAuditService adminAuditService) {
        this.serviceDAO = serviceDAO;
        this.invocationLogDAO = invocationLogDAO;
        this.permissionService = permissionService;
        this.adminAuditService = adminAuditService;
    }

    public McpServiceAccess getAccess(String serviceId) {
        return toAccess(editable(serviceId));
    }

    /** Replaces the key; the previous key stops working immediately. */
    @Transactional
    public McpServiceAccess rotateKey(String serviceId, String userId) {
        McpServicePO po = editable(serviceId);
        McpAccessKey.issue(po, userId);
        McpServicePO saved = serviceDAO.save(po);
        adminAuditService.record(AuditTargetType.MCP_SERVICE, saved.getId(), saved.getName(),
            AuditAction.ROTATE_ACCESS_KEY, null, null);
        return toAccess(saved);
    }

    /**
     * Replaces the caller restrictions. Allowlist entries are trimmed and blank ones dropped; an empty allowlist
     * allows any address, and a null timeout leaves only the per-tool limits.
     */
    @Transactional
    public McpServiceAccess updatePolicy(String serviceId, List<String> ipAllowlist, Integer callTimeoutSeconds) {
        McpServicePO po = editable(serviceId);
        List<String> entries = McpIpAllowlist.normalize(ipAllowlist);
        if (callTimeoutSeconds != null
            && (callTimeoutSeconds < MIN_CALL_TIMEOUT_SECONDS || callTimeoutSeconds > MAX_CALL_TIMEOUT_SECONDS)) {
            throw new DatiException(ErrorCode.MS_CALL_TIMEOUT_INVALID, MIN_CALL_TIMEOUT_SECONDS, MAX_CALL_TIMEOUT_SECONDS);
        }
        po.setIpAllowlist(entries.isEmpty() ? null : String.join("\n", entries));
        po.setCallTimeoutSeconds(callTimeoutSeconds);
        return toAccess(serviceDAO.save(po));
    }

    private McpServicePO editable(String serviceId) {
        McpServicePO po = serviceDAO.findById(serviceId)
            .orElseThrow(() -> new DatiException(ErrorCode.MS_SERVICE_NOT_FOUND, serviceId));
        permissionService.requireCurrentUser(ResourceType.MCP_SERVICE, serviceId, Permission.EDIT, po.getCreatedBy());
        return po;
    }

    private McpServiceAccess toAccess(McpServicePO po) {
        Optional<McpInvocationLogPO> last = invocationLogDAO.findFirstByServiceIdOrderByCreatedAtDesc(po.getId());
        return new McpServiceAccess(EncryptionUtils.decrypt(po.getAccessKey()), po.getAccessKeyRotatedAt(),
            po.getAccessKeyRotatedBy(), McpIpAllowlist.entries(po.getIpAllowlist()), po.getCallTimeoutSeconds(),
            last.map(McpInvocationLogPO::getCreatedAt).orElse(null), last.map(McpInvocationLogPO::getClientIp).orElse(null));
    }
}
