package com.dati.mcp.domain.service;

import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.datasource.repository.dao.DataSourceDAO;
import com.dati.mcp.domain.model.McpDataScopeAccessMode;
import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.domain.model.McpServiceDataScope;
import com.dati.mcp.repository.dao.McpServiceDAO;
import com.dati.mcp.repository.dao.McpServiceDataScopeDAO;
import com.dati.mcp.repository.mapper.McpServiceDataScopeMapper;
import com.dati.mcp.repository.po.McpServiceDataScopePO;
import com.dati.mcp.repository.po.McpServicePO;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.model.Subject;
import com.dati.semantic.domain.service.SubjectService;
import com.dati.semantic.repository.dao.SubjectDAO;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class McpServiceDataScopeService {

    private final McpServiceDataScopeDAO dataScopeDAO;
    private final SubjectService subjectService;
    private final McpServiceDAO mcpServiceDAO;
    private final DataSourceDAO dataSourceDAO;
    private final SubjectDAO subjectDAO;
    private final PermissionService permissionService;

    public McpServiceDataScopeService(McpServiceDataScopeDAO dataScopeDAO,
                                       SubjectService subjectService,
                                       McpServiceDAO mcpServiceDAO,
                                       DataSourceDAO dataSourceDAO,
                                       SubjectDAO subjectDAO,
                                       PermissionService permissionService) {
        this.dataScopeDAO = dataScopeDAO;
        this.subjectService = subjectService;
        this.mcpServiceDAO = mcpServiceDAO;
        this.dataSourceDAO = dataSourceDAO;
        this.subjectDAO = subjectDAO;
        this.permissionService = permissionService;
    }

    @Transactional
    public void saveDataScope(String serviceId, List<McpServiceDataScope> scopes) {
        McpServicePO servicePO = mcpServiceDAO.findById(serviceId)
                .orElseThrow(() -> new DatiException(ErrorCode.MS_SERVICE_NOT_FOUND, serviceId));
        permissionService.requireMcpService(servicePO, Permission.EDIT);
        validateScopePermission(scopes);
        normalizeAndValidateScopes(scopes);
        List<McpServiceDataScopePO> existing = new ArrayList<>(dataScopeDAO.findAllByServiceId(serviceId));
        String actor = RequestContext.currentUserId();
        List<McpServiceDataScopePO> inserted = new ArrayList<>();
        if (scopes != null) {
            for (McpServiceDataScope scope : scopes) {
                McpServiceDataScopePO match = findUnchanged(existing, scope);
                if (match != null) {
                    existing.remove(match);
                    continue;
                }
                McpServiceDataScopePO po = McpServiceDataScopeMapper.toPO(scope);
                po.setServiceId(serviceId);
                if (actor != null) {
                    po.setCreatedBy(actor);
                    po.setUpdatedBy(actor);
                }
                inserted.add(po);
            }
        }
        if (!existing.isEmpty()) {
            dataScopeDAO.deleteAll(existing);
        }
        if (!inserted.isEmpty()) {
            dataScopeDAO.saveAll(inserted);
        }
    }

    private McpServiceDataScopePO findUnchanged(List<McpServiceDataScopePO> existing, McpServiceDataScope scope) {
        for (McpServiceDataScopePO po : existing) {
            if (po.getScopeType() == scope.getScopeType()
                    && Objects.equals(po.getReferenceId(), scope.getReferenceId())
                    && po.getAccessMode() == scope.getAccessMode()
                    && sameSchemaSet(po.getAllowedSchemas(), scope.getAllowedSchemas())) {
                return po;
            }
        }
        return null;
    }

    /** Allowed schemas form a set; their order in the stored list carries no meaning. */
    private static boolean sameSchemaSet(List<String> stored, List<String> requested) {
        return new HashSet<>(Objects.requireNonNullElse(stored, List.of()))
                .equals(new HashSet<>(Objects.requireNonNullElse(requested, List.of())));
    }

    public List<McpServiceDataScope> getDataScope(String serviceId) {
        McpServicePO servicePO = mcpServiceDAO.findById(serviceId)
                .orElseThrow(() -> new DatiException(ErrorCode.MS_SERVICE_NOT_FOUND, serviceId));
        permissionService.requireMcpService(servicePO, Permission.VIEW);
        return dataScopeDAO.findAllByServiceId(serviceId).stream()
                .map(McpServiceDataScopeMapper::toModel)
                .toList();
    }

    /** Checks that every data source or subject a scope references exists. */
    public void validateScopePermission(List<McpServiceDataScope> scopes) {
        if (scopes == null) {
            return;
        }
        for (McpServiceDataScope scope : scopes) {
            if (scope.getScopeType() == McpDataScopeType.DATA_SOURCE) {
                dataSourceDAO.findById(scope.getReferenceId())
                        .orElseThrow(() -> new DatiException(ErrorCode.DS_NOT_FOUND, scope.getReferenceId()));
            } else if (scope.getScopeType() == McpDataScopeType.SUBJECT) {
                subjectDAO.findById(scope.getReferenceId())
                        .orElseThrow(() -> new DatiException(ErrorCode.SM_SUBJECT_NOT_FOUND, scope.getReferenceId()));
            }
        }
    }

    /**
     * Normalizes access configuration and validates it before persistence.
     * SUBJECT scopes are always IMPORTED_TABLES; IMPORTED_TABLES clears allowed schemas;
     * SCHEMA_SCOPE requires at least one non-blank schema.
     */
    public void normalizeAndValidateScopes(List<McpServiceDataScope> scopes) {
        if (scopes == null) {
            return;
        }
        for (McpServiceDataScope scope : scopes) {
            if (scope.getScopeType() == null) {
                throw new DatiException(ErrorCode.INVALID_PARAMETER, "scope_type is required");
            }
            if (scope.getScopeType() == McpDataScopeType.SUBJECT) {
                scope.setAccessMode(McpDataScopeAccessMode.IMPORTED_TABLES);
                scope.setAllowedSchemas(new ArrayList<>());
                continue;
            }

            McpDataScopeAccessMode accessMode = scope.getAccessMode() != null
                    ? scope.getAccessMode() : McpDataScopeAccessMode.IMPORTED_TABLES;
            scope.setAccessMode(accessMode);

            if (accessMode == McpDataScopeAccessMode.IMPORTED_TABLES) {
                scope.setAllowedSchemas(new ArrayList<>());
                continue;
            }

            List<String> schemas = normalizeSchemas(scope.getAllowedSchemas());
            if (schemas.isEmpty()) {
                throw new DatiException(ErrorCode.INVALID_PARAMETER,
                        "SCHEMA_SCOPE requires at least one allowed schema");
            }
            scope.setAllowedSchemas(schemas);
        }
    }

    private List<String> normalizeSchemas(List<String> schemas) {
        if (schemas == null || schemas.isEmpty()) {
            return new ArrayList<>();
        }
        Set<String> normalized = new LinkedHashSet<>();
        for (String schema : schemas) {
            if (schema != null && !schema.isBlank()) {
                normalized.add(schema.trim());
            }
        }
        return new ArrayList<>(normalized);
    }

    public Set<String> getResolvedDataSourceIds(String serviceId) {
        List<McpServiceDataScope> scopes = dataScopeDAO.findAllByServiceId(serviceId).stream()
                .map(McpServiceDataScopeMapper::toModel)
                .toList();

        Set<String> dsIds = new LinkedHashSet<>();

        for (McpServiceDataScope scope : scopes) {
            if (scope.getScopeType() == McpDataScopeType.DATA_SOURCE) {
                dsIds.add(scope.getReferenceId());
            }
        }

        List<String> subjectIds = scopes.stream()
                .filter(s -> s.getScopeType() == McpDataScopeType.SUBJECT)
                .map(McpServiceDataScope::getReferenceId)
                .distinct()
                .toList();

        if (!subjectIds.isEmpty()) {
            List<Subject> subjects = subjectService.getSubjectsByIds(subjectIds);
            Set<String> subjectDsIds = subjects.stream()
                    .map(Subject::getDatasourceId)
                    .filter(Objects::nonNull)
                    .collect(Collectors.toSet());
            dsIds.addAll(subjectDsIds);
        }

        return dsIds;
    }

}
