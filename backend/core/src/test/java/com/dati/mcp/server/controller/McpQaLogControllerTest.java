package com.dati.mcp.server.controller;

import com.dati.TestFixtures;
import com.dati.mcp.domain.service.McpQaLogService;
import com.dati.mcp.repository.po.McpQaLogPO;
import com.dati.mcp.server.assembler.McpUsageAssembler;
import com.dati.mcp.server.pojo.McpQaLogVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(McpQaLogController.class)
@ActiveProfiles("test")
@AutoConfigureMockMvc(addFilters = false)
@DisplayName("McpQaLogController integration tests")
class McpQaLogControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private McpQaLogService qaLogService;

    @MockitoBean
    private McpUsageAssembler usageAssembler;

    private McpQaLogPO row;

    @BeforeEach
    void setUp() {
        row = new McpQaLogPO();
        row.setId("qa-001");
        row.setServiceId(TestFixtures.TEST_MCP_SERVICE_ID);
        row.setSnapshotVersion(2);
        row.setClientIp("10.1.2.3");
        row.setClientApp("WorkBuddy");
        row.setUserAgent("WorkBuddy/2.0");
        row.setQuestion("上月产量多少？");
        row.setAnswerSummary("上月产量 1,200 吨。");
        row.setOutcome("answered");
        row.setKnowledgeGaps("缺「产量」口径");
        row.setCreatedAt(Instant.parse("2026-12-16T08:00:00Z"));

        McpQaLogVO vo = new McpQaLogVO();
        vo.setId(row.getId());
        vo.setServiceId(row.getServiceId());
        vo.setSnapshotVersion(row.getSnapshotVersion());
        vo.setClientIp(row.getClientIp());
        vo.setClientApp(row.getClientApp());
        vo.setUserAgent(row.getUserAgent());
        vo.setQuestion(row.getQuestion());
        vo.setAnswerSummary(row.getAnswerSummary());
        vo.setOutcome(row.getOutcome());
        vo.setKnowledgeGaps(row.getKnowledgeGaps());
        vo.setCreatedAt(row.getCreatedAt());

        when(qaLogService.list(eq(TestFixtures.TEST_MCP_SERVICE_ID), any(), any(), any(), any(), any(), any(), any()))
            .thenReturn(new PageImpl<>(List.of(row)));
        when(usageAssembler.toQaLogVO(any(McpQaLogPO.class))).thenReturn(vo);
    }

    @Test
    @DisplayName("GET /qa-logs returns a page of recorded turns as snake_case fields")
    void listsQaLogs() throws Exception {
        mockMvc.perform(get("/v1/mcp-services/{id}/qa-logs", TestFixtures.TEST_MCP_SERVICE_ID)
                .param("page", "1")
                .param("size", "10"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.total").value(1))
            .andExpect(jsonPath("$.data[0].id").value("qa-001"))
            .andExpect(jsonPath("$.data[0].client_app").value("WorkBuddy"))
            .andExpect(jsonPath("$.data[0].user_agent").value("WorkBuddy/2.0"))
            .andExpect(jsonPath("$.data[0].answer_summary").value("上月产量 1,200 吨。"))
            .andExpect(jsonPath("$.data[0].knowledge_gaps").value("缺「产量」口径"))
            .andExpect(jsonPath("$.data[0].snapshot_version").value(2));
    }

    @Test
    @DisplayName("GET /qa-logs passes every filter and sorts newest first")
    void passesFiltersAndSortsNewestFirst() throws Exception {
        mockMvc.perform(get("/v1/mcp-services/{id}/qa-logs", TestFixtures.TEST_MCP_SERVICE_ID)
                .param("keyword", "产量")
                .param("client_app", "WorkBuddy")
                .param("outcome", "partial")
                .param("has_gaps", "true")
                .param("from", "2026-12-01T00:00:00Z")
                .param("to", "2026-12-16T00:00:00Z")
                .param("page", "2")
                .param("size", "5"))
            .andExpect(status().isOk());

        verify(qaLogService).list(eq(TestFixtures.TEST_MCP_SERVICE_ID), eq("产量"), eq("WorkBuddy"),
            eq("partial"), eq(true), eq(Instant.parse("2026-12-01T00:00:00Z")),
            eq(Instant.parse("2026-12-16T00:00:00Z")),
            argThat(pageable -> pageable.getPageNumber() == 1 && pageable.getPageSize() == 5
                && pageable.getSort().toString().contains("createdAt: DESC")));
    }

    @Test
    @DisplayName("GET /qa-logs answers 400 when from is not earlier than to")
    void rejectsReversedWindow() throws Exception {
        mockMvc.perform(get("/v1/mcp-services/{id}/qa-logs", TestFixtures.TEST_MCP_SERVICE_ID)
                .param("from", "2026-12-16T00:00:00Z")
                .param("to", "2026-12-01T00:00:00Z"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.message").value("Request parameter error: from must be earlier than to"));
    }

    @Test
    @DisplayName("GET /qa-logs omits an absent filter instead of sending a blank one")
    void absentFiltersStayNull() throws Exception {
        mockMvc.perform(get("/v1/mcp-services/{id}/qa-logs", TestFixtures.TEST_MCP_SERVICE_ID))
            .andExpect(status().isOk());

        verify(qaLogService).list(eq(TestFixtures.TEST_MCP_SERVICE_ID), isNull(), isNull(), isNull(),
            isNull(), isNull(), isNull(), any(Pageable.class));
    }
}