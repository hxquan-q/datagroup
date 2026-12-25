package com.dati.mcp.audit;

import com.dati.auth.authentication.User;
import com.dati.auth.domain.model.UserRole;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.base.pojo.PageReq;
import com.dati.mcp.repository.dao.McpServiceDAO;
import com.dati.mcp.repository.po.McpServicePO;
import com.dati.permission.domain.service.PermissionService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class McpAuditControllerTest {
    @AfterEach
    void clear() {
        RequestContext.clear();
    }

    @Test
    void restrictsReadsToAdministratorsAndPassesEveryFilter() {
        var services = mock(McpServiceDAO.class);
        var permissions = mock(PermissionService.class);
        var store = mock(McpAuditStore.class);
        var controller = new McpAuditController(services, permissions, store);
        var service = new McpServicePO();
        service.setCreatedBy("owner");
        when(services.findById("service")).thenReturn(Optional.of(service));
        var user = new User();
        user.setId("owner");
        user.setName("principal");
        RequestContext.setUser(user);
        var page = new PageReq();
        page.setPage(2);
        var from = Instant.parse("2026-01-01T00:00:00Z");
        var to = from.plusSeconds(60);
        doThrow(new DatiException(ErrorCode.PERMISSION_DENIED)).when(permissions).requireAdmin();
        assertThatThrownBy(() -> controller.listMcpAuditLogs("service", "query_metric",
                McpAuditController.Status.ERROR, from, to, page))
            .isInstanceOfSatisfying(DatiException.class,
                e -> org.assertj.core.api.Assertions.assertThat(e.getCode()).isEqualTo(ErrorCode.PERMISSION_DENIED));
        verifyNoInteractions(services, store);

        org.mockito.Mockito.reset(permissions);
        user.setRole(UserRole.ADMIN);
        when(store.list("service", "query_metric", "ERROR", from, to, page.toPageRequest())).thenReturn(Page.empty());
        controller.listMcpAuditLogs("service", "query_metric", McpAuditController.Status.ERROR, from, to, page);
        verify(store).list("service", "query_metric", "ERROR", from, to, page.toPageRequest());
    }
}
