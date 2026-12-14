package com.dati.semantic.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.repository.dao.McpServiceDataScopeDAO;
import com.dati.mcp.repository.po.McpServiceDataScopePO;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.model.AssistantPageContext;
import com.dati.semantic.repository.dao.SubjectDAO;
import com.dati.semantic.repository.dao.SubjectTableDAO;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AssistantToolScopeTest {
    @Test
    void publishedScopeUsesOnlyReadableSnapshotSubjects() {
        var active = new AssistantGovernedQuery.Publication("service", "snapshot", 1,
            new com.dati.mcp.domain.model.McpServiceSnapshot.SnapshotContent(), java.util.Set.of("s1"));
        var scope = AssistantToolScope.published(active, false);
        assertThat(scope.includes("s1")).isTrue();
        assertThat(scope.includes("draft")).isFalse();
        assertThat(scope.canQuery()).isFalse();
    }

    @Test
    void viewersGetCatalogScopeAndGovernedQueryTools() {
        var permissions = mock(PermissionService.class);
        var scopeDAO = mock(McpServiceDataScopeDAO.class);
        var subject = new McpServiceDataScopePO();
        subject.setScopeType(McpDataScopeType.SUBJECT);
        subject.setReferenceId("subject");
        when(scopeDAO.findAllByServiceId("service")).thenReturn(List.of(subject));
        var resolver = new AssistantToolScope(permissions, mock(SubjectDAO.class), mock(SubjectTableDAO.class),
            mock(TableInfoDAO.class), scopeDAO);
        var context = new AssistantPageContext(null, "service", null, null, null);

        var viewer = resolver.resolve(context, true);
        verify(permissions).requireMcpService("service", Permission.VIEW);
        assertThat(viewer.subjects()).containsExactly("subject");
        assertThat(viewer.serviceId()).isEqualTo("service");
        assertThat(viewer.canQuery()).isTrue();
    }
    @Test
    void disabledMcpKeepsAMcpOnlySubjectScopeAndRequiresCurrentPermission() {
        var permissions = mock(PermissionService.class);
        var scopeDAO = mock(McpServiceDataScopeDAO.class);
        var subject = new McpServiceDataScopePO();
        subject.setScopeType(McpDataScopeType.SUBJECT);
        subject.setReferenceId("scoped-subject");
        when(scopeDAO.findAllByServiceId("old-service")).thenReturn(List.of(subject));
        var resolver = new AssistantToolScope(permissions, mock(SubjectDAO.class), mock(SubjectTableDAO.class),
            mock(TableInfoDAO.class), scopeDAO);
        var context = new AssistantPageContext(null, "old-service", null, null, null);

        var restricted = resolver.resolve(context, false);
        assertThat(restricted.subjects()).containsExactly("scoped-subject");
        assertThat(restricted.includes("outside-subject")).isFalse();
        assertThat(restricted.serviceId()).isEqualTo("old-service");
        assertThat(restricted.canQuery()).isFalse();

        doThrow(new DatiException(ErrorCode.PERMISSION_DENIED))
            .when(permissions).requireMcpService("revoked", Permission.VIEW);
        doThrow(new DatiException(ErrorCode.MS_SERVICE_NOT_FOUND))
            .when(permissions).requireMcpService("missing", Permission.VIEW);
        for (String id : List.of("revoked", "missing")) {
            assertThatThrownBy(() -> resolver.resolve(new AssistantPageContext(null, id, null, null, null), false))
                .isInstanceOf(DatiException.class);
            verify(scopeDAO, never()).findAllByServiceId(id);
        }
    }
}
