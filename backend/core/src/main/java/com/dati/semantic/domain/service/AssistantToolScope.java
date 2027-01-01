package com.dati.semantic.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.repository.dao.McpServiceDataScopeDAO;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.model.AssistantPageContext;
import com.dati.semantic.domain.model.AssistantArtifacts.ReadScope;
import com.dati.semantic.repository.dao.SubjectDAO;
import com.dati.semantic.repository.dao.SubjectTableDAO;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.Set;

@Component
public class AssistantToolScope {
    public record Scope(Set<String> subjects, String serviceId, boolean canQuery) {
        boolean includes(String subjectId) {
            return subjects == null || subjects.contains(subjectId);
        }
    }

    static Scope published(AssistantGovernedQuery.Publication publication, boolean mcpEnabled) {
        return new Scope(publication.subjects(), publication.serviceId(), mcpEnabled);
    }

    static boolean canRead(ReadScope scope, PermissionService permissions) {
        return scope.serviceIds().stream().allMatch(id -> permissions.canMcpService(id, Permission.VIEW))
            && scope.subjectIds().stream().allMatch(id -> permissions.canSubject(id, Permission.VIEW))
            && scope.editServiceIds().stream().allMatch(id -> permissions.canMcpService(id, Permission.EDIT));
    }

    private final PermissionService permissions;
    private final SubjectDAO subjects;
    private final SubjectTableDAO subjectTables;
    private final TableInfoDAO tables;
    private final McpServiceDataScopeDAO scopes;

    public AssistantToolScope(PermissionService permissions, SubjectDAO subjects, SubjectTableDAO subjectTables,
                              TableInfoDAO tables, McpServiceDataScopeDAO scopes) {
        this.permissions = permissions;
        this.subjects = subjects;
        this.subjectTables = subjectTables;
        this.tables = tables;
        this.scopes = scopes;
    }

    public Scope resolve(AssistantPageContext context, boolean mcpEnabled) {
        if (context == null) return new Scope(null, null, false);
        if (context.subjectId() != null) {
            permissions.requireSubject(context.subjectId(), Permission.VIEW);
            return new Scope(Set.of(context.subjectId()), null, false);
        }
        if (context.mcpServiceId() != null) {
            String serviceId = context.mcpServiceId();
            permissions.requireMcpService(serviceId, Permission.VIEW);
            var ids = new HashSet<String>();
            for (var scope : scopes.findAllByServiceId(serviceId)) {
                if (scope.getScopeType() == McpDataScopeType.SUBJECT) ids.add(scope.getReferenceId());
            }
            return new Scope(Set.copyOf(ids), serviceId, mcpEnabled);
        }
        if (context.datasourceId() != null) {
            String source = context.datasourceId();
            permissions.requireDataSource(source, Permission.VIEW);
            String table = context.tableId();
            if (table != null && tables.findById(table).filter(item -> source.equals(item.getDataSourceId())).isEmpty()) {
                throw new DatiException(ErrorCode.DS_TABLE_NOT_FOUND, table);
            }
            var ids = new HashSet<String>();
            for (var subject : subjects.findAll()) {
                if (source.equals(subject.getDatasourceId())
                    && (table == null || subjectTables.existsBySubjectIdAndTableId(subject.getId(), table))) {
                    ids.add(subject.getId());
                }
            }
            return new Scope(Set.copyOf(ids), null, false);
        }
        return new Scope(null, null, false);
    }
}
