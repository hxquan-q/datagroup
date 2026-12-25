package com.dati.mcp.audit;

import com.dati.auth.authentication.User;
import com.dati.auth.domain.model.UserRole;
import com.dati.auth.domain.service.AuthenticationService;
import com.dati.base.RequestContext;
import com.dati.base.pojo.PageReq;
import com.dati.mcp.repository.dao.McpServiceDAO;
import com.dati.mcp.repository.po.McpServicePO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(McpAuditController.class)
@ActiveProfiles("test")
@AutoConfigureMockMvc(addFilters = false)
class McpAuditControllerTest {

    private static final Instant FROM = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant TO = FROM.plusSeconds(60);

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private McpServiceDAO services;

    @MockitoBean
    private McpAuditStore store;

    @MockitoBean
    private AuthenticationService authenticationService;

    @BeforeEach
    void setUp() {
        var service = new McpServicePO();
        service.setCreatedBy("owner");
        when(services.findById("service")).thenReturn(Optional.of(service));
        when(authenticationService.authenticate(any())).thenReturn(Optional.of(user(UserRole.ADMIN)));
    }

    @AfterEach
    void clear() {
        RequestContext.clear();
    }

    @Test
    void restrictsReadsToAdministratorsAndPassesEveryFilter() throws Exception {
        PageReq page = new PageReq();
        page.setPage(2);
        when(authenticationService.authenticate(any())).thenReturn(Optional.of(user(UserRole.USER)));

        mockMvc.perform(get("/v1/mcp-services/service/audit-logs")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer test")
                        .param("tool_name", "query_metric")
                        .param("status", "ERROR")
                        .param("from", FROM.toString())
                        .param("to", TO.toString())
                        .param("page", "2"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("PM001"));
        verifyNoInteractions(services, store);

        when(authenticationService.authenticate(any())).thenReturn(Optional.of(user(UserRole.ADMIN)));
        when(store.list(eq("service"), eq("query_metric"), eq("ERROR"), eq(FROM), eq(TO), eq(page.toPageRequest())))
            .thenReturn(Page.empty());

        mockMvc.perform(get("/v1/mcp-services/service/audit-logs")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer test")
                        .param("tool_name", "query_metric")
                        .param("status", "ERROR")
                        .param("from", FROM.toString())
                        .param("to", TO.toString())
                        .param("page", "2"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data").isArray());
        verify(store).list("service", "query_metric", "ERROR", FROM, TO, page.toPageRequest());
    }

    private static User user(UserRole role) {
        User user = new User();
        user.setId("user-id");
        user.setName("user");
        user.setRole(role);
        return user;
    }
}
