package com.dati.permission.domain.service;

import com.dati.auth.authentication.User;
import com.dati.auth.domain.model.UserRole;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.datasource.repository.dao.DataSourceDAO;
import com.dati.datasource.repository.po.DataSourcePO;
import com.dati.mcp.domain.model.McpServiceSnapshot.SnapshotContent;
import com.dati.mcp.domain.service.McpActiveSnapshotCache;
import com.dati.mcp.domain.service.SnapshotCacheScope;
import com.dati.mcp.repository.dao.McpServiceDAO;
import com.dati.mcp.repository.po.McpServicePO;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.model.ResourceType;
import com.dati.permission.repository.dao.ResourceAclDAO;
import com.dati.semantic.repository.dao.SubjectDAO;
import com.dati.semantic.repository.dao.SubjectTableDAO;
import com.dati.semantic.repository.po.SubjectPO;
import com.dati.semantic.repository.po.SubjectTablePO;
import org.springframework.stereotype.Service;

@Service
public class PermissionService {

    private final PermissionChecker checker;
    private final DataSourceDAO dataSourceDAO;
    private final SubjectDAO subjectDAO;
    private final SubjectTableDAO subjectTableDAO;
    private final McpServiceDAO mcpServiceDAO;
    private final McpActiveSnapshotCache snapshotCache;
    private final ResourceAclDAO aclDAO;

    public PermissionService(PermissionChecker checker,
                             DataSourceDAO dataSourceDAO,
                             SubjectDAO subjectDAO,
                             SubjectTableDAO subjectTableDAO,
                             McpServiceDAO mcpServiceDAO,
                             McpActiveSnapshotCache snapshotCache,
                             ResourceAclDAO aclDAO) {
        this.checker = checker;
        this.dataSourceDAO = dataSourceDAO;
        this.subjectDAO = subjectDAO;
        this.subjectTableDAO = subjectTableDAO;
        this.mcpServiceDAO = mcpServiceDAO;
        this.snapshotCache = snapshotCache;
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
        if (!isAdmin(RequestContext.getUser())) {
            throw new DatiException(ErrorCode.PERMISSION_DENIED);
        }
    }

    /**
     * The single permission rule: administrators pass; a subject VIEW grant passes when the user holds an ACL grant
     * on the subject; viewing an MCP service passes when its active snapshot contains at least one subject the user
     * can query. Data sources, mutations and every other resource are administrators only.
     */
    public boolean can(User principal, ResourceType type, String resourceId, Permission permission) {
        if (isAdmin(principal)) {
            return true;
        }
        if (principal == null) {
            return false;
        }
        return switch (type) {
            case SUBJECT -> canQuerySubject(principal, resourceId, permission);
            case MCP_SERVICE -> permission == Permission.VIEW && mcpServiceDAO.findById(resourceId)
                    .map(po -> canViewServiceInSnapshot(principal, po))
                    .orElse(false);
            case DATA_SOURCE -> false;
        };
    }

    public void require(User principal, ResourceType type, String resourceId, Permission permission) {
        if (!can(principal, type, resourceId, permission)) {
            throw new DatiException(ErrorCode.PERMISSION_DENIED);
        }
    }

    /** Require current user to have permission on a data source PO. */
    public void requireDataSource(DataSourcePO po, Permission permission) {
        if (po == null) {
            throw new DatiException(ErrorCode.DS_NOT_FOUND);
        }
        if (!isAdmin(RequestContext.getUser())) {
            throw new DatiException(ErrorCode.PERMISSION_DENIED);
        }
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
        User user = RequestContext.getUser();
        if (isAdmin(user)) {
            return;
        }
        if (user != null && canQuerySubject(user, po.getId(), permission)) {
            return;
        }
        throw new DatiException(ErrorCode.PERMISSION_DENIED);
    }

    /** Evaluate subject permission for the current user without throwing. */
    public boolean canSubject(String subjectId, Permission permission) {
        User user = RequestContext.getUser();
        if (user == null) {
            return false;
        }
        return subjectDAO.findById(subjectId)
                .map(po -> isAdmin(user) || canQuerySubject(user, po.getId(), permission))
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
        User user = RequestContext.getUser();
        if (isAdmin(user)) {
            return;
        }
        if (user != null && permission == Permission.VIEW && canViewServiceInSnapshot(user, po)) {
            return;
        }
        throw new DatiException(ErrorCode.PERMISSION_DENIED);
    }

    /** Require current user to have permission on an MCP service by ID. */
    public void requireMcpService(String serviceId, Permission permission) {
        McpServicePO po = mcpServiceDAO.findById(serviceId)
                .orElseThrow(() -> new DatiException(ErrorCode.MS_SERVICE_NOT_FOUND, serviceId));
        requireMcpService(po, permission);
    }

    public boolean canMcpService(String serviceId, Permission permission) {
        User user = RequestContext.getUser();
        if (user == null) {
            return false;
        }
        return mcpServiceDAO.findById(serviceId)
                .map(po -> isAdmin(user)
                        || (permission == Permission.VIEW && canViewServiceInSnapshot(user, po)))
                .orElse(false);
    }

    /** Require the current user to be able to query at least one subject that contains the table. */
    public void requireTable(String tableId) {
        User user = RequestContext.getUser();
        if (isAdmin(user)) {
            return;
        }
        if (user != null) {
            for (SubjectTablePO link : subjectTableDAO.findByTableId(tableId)) {
                if (checker.can(user.getId(), ResourceType.SUBJECT, link.getSubjectId(), Permission.VIEW)) {
                    return;
                }
            }
        }
        throw new DatiException(ErrorCode.PERMISSION_DENIED);
    }

    private boolean canQuerySubject(User principal, String subjectId, Permission permission) {
        return permission == Permission.VIEW
                && checker.can(principal.getId(), ResourceType.SUBJECT, subjectId, permission);
    }

    private boolean canViewServiceInSnapshot(User principal, McpServicePO po) {
        SnapshotContent content = snapshotCache.get(po.getId(), po.getActiveVersionId());
        if (content == null) {
            return false;
        }
        return SnapshotCacheScope.subjects(content).stream()
                .anyMatch(subjectId -> checker.can(principal.getId(), ResourceType.SUBJECT, subjectId, Permission.VIEW));
    }
}
