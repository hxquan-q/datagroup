package com.dati.semantic.domain.service;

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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AssistantToolScopeTest {
    @Test
    void viewersKeepCatalogScopeButOnlyEditorsGetGovernedQueryTools() {
        var permissions = mock(PermissionService.class);
        var scopeDAO = mock(McpServiceDataScopeDAO.class);
        var subject = new McpServiceDataScopePO();
        subject.setScopeType(McpDataScopeType.SUBJECT);
        subject.setReferenceId("subject");
        when(scopeDAO.findAllByServiceId("service")).thenReturn(List.of(subject));
        var resolver = new AssistantToolScope(permissions, mock(SubjectDAO.class), mock(SubjectTableDAO.class),
            mock(TableInfoDAO.class), scopeDAO);
        var context = new AssistantPageContext(null, "service", null, null);

        var viewer = resolver.resolve(context);
        verify(permissions).requireMcpService("service", Permission.VIEW);
        assertThat(viewer.subjects()).containsExactly("subject");
        assertThat(viewer.serviceId()).isEqualTo("service");
        assertThat(viewer.canQuery()).isFalse();

        when(permissions.canMcpService("service", Permission.EDIT)).thenReturn(true);
        assertThat(resolver.resolve(context).canQuery()).isTrue();
    }
}
