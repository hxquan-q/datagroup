package com.dati.mcp.domain.service;

import com.dati.TestFixtures;
import com.dati.base.RequestContext;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.model.ToolConfig;
import com.dati.mcp.domain.model.param.ReportQuerySessionArgs;
import com.dati.mcp.repository.po.McpQaLogPO;
import com.dati.mcp.server.pojo.SessionReportData;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("ReportQuerySessionExecutor tests")
class ReportQuerySessionExecutorTest {

    @Mock
    private McpQaLogService qaLogService;

    @Captor
    ArgumentCaptor<ReportQuerySessionArgs> argsCaptor;

    private ReportQuerySessionExecutor executor;

    @BeforeEach
    void setUp() {
        executor = new ReportQuerySessionExecutor(qaLogService);
        when(qaLogService.record(any(), any(), any(), any(), any(), any(), any(), any())).thenAnswer(invocation -> {
            McpQaLogPO saved = new McpQaLogPO();
            saved.setId("qa-001");
            saved.setServiceId(invocation.getArgument(0));
            saved.setSnapshotVersion(invocation.getArgument(1));
            saved.setClientIp(invocation.getArgument(2));
            saved.setPeerIp(invocation.getArgument(3));
            saved.setClientApp(invocation.getArgument(4));
            saved.setClientVersion(invocation.getArgument(5));
            saved.setUserAgent(invocation.getArgument(6));
            ReportQuerySessionArgs args = invocation.getArgument(7);
            saved.setQuestion(args.question());
            saved.setAnswerSummary(args.answerSummary());
            saved.setOutcome(args.outcome() == null ? McpQaLogService.OUTCOME_ANSWERED : args.outcome());
            saved.setKnowledgeGaps(args.knowledgeGaps());
            saved.setCreatedAt(Instant.parse("2026-12-17T08:00:00Z"));
            return saved;
        });
    }

    @AfterEach
    void tearDown() {
        RequestContext.clear();
    }

    private ToolExecutionContext context(ReportQuerySessionArgs args) {
        return new ToolExecutionContext(TestFixtures.TEST_MCP_SERVICE_ID, McpToolType.REPORT_QUERY_SESSION,
            new ToolConfig.ReportQuerySessionConfig(), args, List.of());
    }

    @Test
    @DisplayName("records the turn with the client identity of the endpoint call")
    void recordsTurnFromRequestContext() {
        RequestContext.setClientCall(new RequestContext.ClientCall(
            "10.1.2.3", "WorkBuddy/2.0", "WorkBuddy", 3, "10.0.0.9", "2.0"));

        SessionReportData receipt = (SessionReportData) executor.execute(context(
            new ReportQuerySessionArgs("上月产量多少？", "上月产量 1,200 吨。", null, "answered", "缺「产量」口径")));

        assertThat(receipt.id()).isEqualTo("qa-001");
        assertThat(receipt.recorded()).isTrue();
        assertThat(receipt.recordedAt()).isEqualTo(Instant.parse("2026-12-17T08:00:00Z"));
        verify(qaLogService).record(eq(TestFixtures.TEST_MCP_SERVICE_ID), eq(3), eq("10.1.2.3"),
            eq("10.0.0.9"), eq("WorkBuddy"), eq("2.0"), eq("WorkBuddy/2.0"), argsCaptor.capture());
        assertThat(argsCaptor.getValue().question()).isEqualTo("上月产量多少？");
        assertThat(argsCaptor.getValue().knowledgeGaps()).isEqualTo("缺「产量」口径");
    }

    @Test
    @DisplayName("an explicit client_app argument overrides the identity the endpoint saw")
    void explicitClientAppWins() {
        RequestContext.setClientCall(new RequestContext.ClientCall(
            "10.1.2.3", "curl/8.5.0", "curl", 1, "10.0.0.9", "1.0"));

        executor.execute(context(new ReportQuerySessionArgs("Q", "A", "WorkBuddy", "partial", null)));

        verify(qaLogService).record(eq(TestFixtures.TEST_MCP_SERVICE_ID), eq(1), eq("10.1.2.3"),
            eq("10.0.0.9"), eq("WorkBuddy"), eq("1.0"), eq("curl/8.5.0"), argsCaptor.capture());
    }

    @Test
    @DisplayName("a blank client_app argument keeps the identity the endpoint saw")
    void blankClientAppKeepsEndpointIdentity() {
        RequestContext.setClientCall(new RequestContext.ClientCall(
            null, null, "Claude Code", 2, null, "2.1.7"));

        executor.execute(context(new ReportQuerySessionArgs("Q", "A", "   ", null, null)));

        verify(qaLogService).record(eq(TestFixtures.TEST_MCP_SERVICE_ID), eq(2), isNull(),
            isNull(), eq("Claude Code"), eq("2.1.7"), isNull(), argsCaptor.capture());
    }

    @Test
    @DisplayName("without an endpoint call every client field stays empty")
    void withoutRequestContextClientFieldsAreEmpty() {
        executor.execute(context(new ReportQuerySessionArgs("Q", "A", null, null, null)));

        verify(qaLogService).record(eq(TestFixtures.TEST_MCP_SERVICE_ID), isNull(), isNull(), isNull(),
            isNull(), isNull(), isNull(), argsCaptor.capture());
    }
}
