package com.dati.permission.domain.service;

import com.dati.auth.authentication.User;
import com.dati.auth.domain.model.UserRole;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.datasource.repository.dao.DataSourceDAO;
import com.dati.datasource.repository.po.DataSourcePO;
import com.dati.mcp.repository.dao.McpServiceDAO;
import com.dati.mcp.repository.po.McpServicePO;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.model.ResourceType;
import com.dati.permission.repository.dao.ResourceAclDAO;
import com.dati.semantic.repository.dao.SubjectDAO;
import com.dati.semantic.repository.po.SubjectPO;
import org.springframework.stereotype.Service;

@Service
public class PermissionService {

    private final PermissionChecker checker;
    private final DataSourceDAO dataSourceDAO;
    private final SubjectDAO subjectDAO;
    private final McpServiceDAO mcpServiceDAO;
    private final ResourceAclDAO aclDAO;

    public PermissionService(PermissionChecker checker,
                             DataSourceDAO dataSourceDAO,
                             SubjectDAO subjectDAO,
                             McpServiceDAO mcpServiceDAO,
                             ResourceAclDAO aclDAO) {
        this.checker = checker;
        this.dataSourceDAO = dataSourceDAO;
        this.subjectDAO = subjectDAO;
        this.mcpServiceDAO = mcpServiceDAO;
        this.aclDAO = aclDAO;
    }

    /** Remove all ACL grants after a resource has been deleted. */
    public void onResourceDeleted(ResourceType type, String resourceId) {
        aclDAO.deleteByResourceTypeAndResourceId(type, resourceId);
    }

    /** Whether the user holds the global administrator role. */
    public boolean isAdmin(User user) {
        return user != null && user.getRole() == UserRole.ADMIN;
    }

    /** Requires the current user to be a global administrator. */
    public void requireAdmin() {
        User user = RequestContext.getUser();
        if (!isAdmin(user)) {
            throw new DatiException(ErrorCode.PERMISSION_DENIED);
        }
    }

    /**
     * Evaluation order: global administrator role, then resource creator owner (user UUID matching createdBy),
     * then PermissionChecker (ACL principal is the user UUID). A null ownerId skips the owner check when the
     * caller has not loaded the resource.
     */
    public boolean can(User principal, ResourceType type, String resourceId,
                       Permission permission, String ownerId) {
        if (isAdmin(principal)) {
            return true;
        }
        if (ownerId != null && ownerId.equals(principal.getId())) {
            return true;
        }
        return checker.can(principal.getId(), type, resourceId, permission);
    }

    public void require(User principal, ResourceType type, String resourceId,
                        Permission permission, String ownerId) {
        if (!can(principal, type, resourceId, permission, ownerId)) {
            throw new DatiException(ErrorCode.PERMISSION_DENIED);
        }
    }

    /** Evaluate permission with current user context: userId for owner/ACL, role for admin. */
    public void requireCurrentUser(ResourceType type, String resourceId,
                                   Permission permission, String ownerId) {
        User user = RequestContext.getUser();
        require(user, type, resourceId, permission, ownerId);
    }

    /** Require current user to have permission on a data source PO. */
    public void requireDataSource(DataSourcePO po, Permission permission) {
        if (po == null) {
            throw new DatiException(ErrorCode.DS_NOT_FOUND);
        }
        requireCurrentUser(ResourceType.DATA_SOURCE, po.getId(), permission, po.getCreatedBy());
    }

    /** Require current user to have permission on a data source by ID. */
    public void requireDataSource(String datasourceId, Permission permission) {
        DataSourcePO po = dataSourceDAO.findById(datasourceId)
                .orElseThrow(() -> new DatiException(ErrorCode.DS_NOT_FOUND, datasourceId));
        requireDataSource(po, permission);
    }

    /** Require current user to have permission on a subject PO. */
    public void requireSubject(SubjectPO po, Permission permission) {
        if (po == null) {
            throw new DatiException(ErrorCode.SM_SUBJECT_NOT_FOUND);
        }
        requireCurrentUser(ResourceType.SUBJECT, po.getId(), permission, po.getCreatedBy());
    }

    /** Evaluate subject permission for the current user without throwing. */
    public boolean canSubject(String subjectId, Permission permission) {
        return subjectDAO.findById(subjectId)
            .map(po -> {
                User user = RequestContext.getUser();
                return can(user, ResourceType.SUBJECT, po.getId(), permission, po.getCreatedBy());
            })
            .orElse(false);
    }

    /** Require current user to have permission on a subject by ID. */
    public void requireSubject(String subjectId, Permission permission) {
        SubjectPO po = subjectDAO.findById(subjectId)
                .orElseThrow(() -> new DatiException(ErrorCode.SM_SUBJECT_NOT_FOUND, subjectId));
        requireSubject(po, permission);
    }

    /** Require current user to have permission on an MCP service PO. */
    public void requireMcpService(McpServicePO po, Permission permission) {
        if (po == null) {
            throw new DatiException(ErrorCode.MS_SERVICE_NOT_FOUND);
        }
        requireCurrentUser(ResourceType.MCP_SERVICE, po.getId(), permission, po.getCreatedBy());
    }

    /** Require current user to have permission on an MCP service by ID. */
    public void requireMcpService(String serviceId, Permission permission) {
        McpServicePO po = mcpServiceDAO.findById(serviceId)
                .orElseThrow(() -> new DatiException(ErrorCode.MS_SERVICE_NOT_FOUND, serviceId));
        requireMcpService(po, permission);
    }

    public boolean canMcpService(String serviceId, Permission permission) {
        User user = RequestContext.getUser();
        return user != null && mcpServiceDAO.findById(serviceId)
            .map(po -> can(user, ResourceType.MCP_SERVICE, serviceId, permission, po.getCreatedBy()))
            .orElse(false);
    }
}
