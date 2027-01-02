package com.dati.semantic.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.common.JsonUtils;
import com.dati.mcp.domain.model.McpQaSourceType;
import com.dati.mcp.domain.model.McpQaTriageStatus;
import com.dati.mcp.domain.service.McpQaLogService;
import com.dati.mcp.repository.dao.McpQaLogDAO;
import com.dati.mcp.repository.po.McpQaLogPO;
import com.dati.semantic.domain.model.AssistantArtifacts;
import com.dati.semantic.domain.model.AssistantArtifacts.MetricEvidence;
import com.dati.semantic.domain.model.AssistantArtifacts.QueryResult;
import com.dati.semantic.domain.model.AssistantArtifacts.ReadScope;
import com.dati.semantic.domain.model.AssistantArtifacts.Source;
import com.dati.semantic.domain.model.AssistantTrace;
import com.dati.semantic.repository.po.AssistantMessagePO;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("AssistantGapLogService chat feedback QA log tests")
class AssistantGapLogServiceTest {

    private static final String SERVICE_ID = "svc-1";
    private static final String PROMPT_ID = "prompt-1";
    private static final String ANSWER_ID = "answer-1";
    private static final int RETENTION_DAYS = 30;
    private static final String CONTEXT =
            "{\"subject_id\":\"sub-1\",\"mcp_service_id\":\"svc-1\",\"datasource_id\":\"ds-1\",\"metric_id\":\"m-1\"}";

    @Mock
    private McpQaLogDAO qaLogDAO;

    @Mock
    private EntityManager persistence;

    private AssistantGapLogService service;

    @BeforeEach
    void setUp() {
        service = new AssistantGapLogService(qaLogDAO, persistence, RETENTION_DAYS);
    }

    @Test
    @DisplayName("report records an answered turn with persisted service context, original snapshot version, and minimal metrics")
    void reportAnsweredTurnCreatesOpenChatFeedbackRow() {
        AssistantMessagePO prompt = prompt("Why is FPY lower this week?", CONTEXT);
        AssistantMessagePO answer = answer(
                "SECRET_ASSISTANT_ANSWER",
                result("First Pass Yield", "fpy", 7, 14,
                        Map.<String, Object>of("workshop", "SECRET_FILTER_VALUE"),
                        List.<List<Object>>of(List.<Object>of("SECRET_ROW_VALUE"))));

        service.report(prompt, answer, "WRONG_ANSWER", "  FPY should exclude rework  ");

        McpQaLogPO row = savedRow();
        assertThat(row.getId()).isNull();
        assertThat(row.getServiceId()).isEqualTo(SERVICE_ID);
        assertThat(row.getSnapshotVersion()).isEqualTo(14);
        assertThat(row.getQuestion()).isEqualTo("Why is FPY lower this week?");
        assertThat(row.getOutcome()).isEqualTo("answered");
        assertThat(row.getSourceType()).isEqualTo(McpQaSourceType.CHAT_FEEDBACK);
        assertThat(row.getSourceCategory()).isEqualTo("WRONG_ANSWER");
        assertThat(row.getSourceMessageId()).isEqualTo(ANSWER_ID);
        assertThat(row.getKnowledgeGaps()).isEqualTo("FPY should exclude rework");
        assertThat(row.getTriageStatus()).isEqualTo(McpQaTriageStatus.OPEN);

        Map<String, Object> summary = JsonUtils.toMap(row.getAnswerSummary());
        assertThat(summary).containsOnlyKeys("category", "metrics")
                .containsEntry("category", "WRONG_ANSWER");
        assertThat(summary.get("metrics")).isEqualTo(List.of(
                Map.of("name", "First Pass Yield", "code", "fpy", "revision", 7)));
        assertThat(row.getAnswerSummary())
                .doesNotContain("FPY should exclude rework", "SECRET_ASSISTANT_ANSWER", "SECRET_FILTER_VALUE",
                        "SECRET_ROW_VALUE", "secret reasoning", "raw tool output", "select secret",
                        "Asia/Shanghai", "workshop");
    }

    @Test
    @DisplayName("report on a failed turn keys by prompt, keeps the description in knowledge_gaps only, and leaves snapshot_version null")
    void reportFailedTurnUsesPromptIdAndNoSnapshotVersion() {
        AssistantMessagePO prompt = prompt("How did yield change?", CONTEXT);

        service.report(prompt, null, "QUERY_FAILED", "  query timed out  ");

        McpQaLogPO row = savedRow();
        assertThat(row.getSourceMessageId()).isEqualTo(PROMPT_ID);
        assertThat(row.getSourceType()).isEqualTo(McpQaSourceType.CHAT_FEEDBACK);
        assertThat(row.getSnapshotVersion()).isNull();
        assertThat(row.getOutcome()).isEqualTo("failed");
        assertThat(row.getKnowledgeGaps()).isEqualTo("query timed out");
        assertThat(row.getTriageStatus()).isEqualTo(McpQaTriageStatus.OPEN);
        assertThat(JsonUtils.toMap(row.getAnswerSummary())).isEqualTo(Map.of("category", "QUERY_FAILED"));
        assertThat(row.getAnswerSummary()).doesNotContain("query timed out");
    }

    @Test
    @DisplayName("report leaves snapshot_version null when result evidence has no service version")
    void reportWithoutEvidenceVersionLeavesSnapshotVersionNull() {
        AssistantMessagePO answer = answer("answer", result("Yield", "yield", 2, null));

        service.report(prompt("question", CONTEXT), answer, "OTHER", "note");

        McpQaLogPO row = savedRow();
        assertThat(row.getSnapshotVersion()).isNull();
        assertThat(row.getOutcome()).isEqualTo("answered");
    }

    @Test
    @DisplayName("report leaves snapshot_version null and preserves each metric ref when results carry unrelated versions")
    void reportWithConflictingEvidenceVersionsLeavesSnapshotVersionNull() {
        AssistantMessagePO answer = answer("answer",
                result("Yield", "yield", 2, 14),
                result("Downtime", "downtime", 5, 15));

        service.report(prompt("question", CONTEXT), answer, "MISSING_KNOWLEDGE", null);

        McpQaLogPO row = savedRow();
        assertThat(row.getSnapshotVersion()).isNull();
        assertThat(row.getKnowledgeGaps()).isNull();
        assertThat(JsonUtils.toMap(row.getAnswerSummary())).containsOnlyKeys("category", "metrics");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> metrics = (List<Map<String, Object>>) JsonUtils.toMap(row.getAnswerSummary())
                .get("metrics");
        assertThat(metrics).containsExactly(
                Map.of("name", "Yield", "code", "yield", "revision", 2),
                Map.of("name", "Downtime", "code", "downtime", "revision", 5));
    }

    @Test
    @DisplayName("report deduplicates identical metric references")
    void reportDeduplicatesMetricReferences() {
        AssistantMessagePO answer = answer("answer",
                result("Yield", "yield", 2, 8),
                result("Yield", "yield", 2, 8));

        service.report(prompt("question", CONTEXT), answer, "WRONG_ANSWER", null);

        McpQaLogPO row = savedRow();
        assertThat(row.getSnapshotVersion()).isEqualTo(8);
        assertThat(JsonUtils.toMap(row.getAnswerSummary()).get("metrics"))
                .isEqualTo(List.of(Map.of("name", "Yield", "code", "yield", "revision", 2)));
    }

    @Test
    @DisplayName("report ignores non-service contexts and malformed persisted context without writing")
    void reportSkipsWhenContextHasNoMcpServiceId() {
        service.report(prompt("question", null), answer("answer"), "OTHER", "note");
        service.report(prompt("question", "{\"subject_id\":\"sub-1\"}"), answer("answer"), "OTHER", "note");
        service.report(prompt("question", "{not-json"), answer("answer"), "OTHER", "note");
        service.report(prompt("question", "{\"mcp_service_id\":\" \"}"), answer("answer"), "OTHER", "note");

        verifyNoInteractions(qaLogDAO);
    }

    @Test
    @DisplayName("report rejects an unsupported category without writing")
    void reportRejectsUnknownCategory() {
        assertThatThrownBy(() -> service.report(prompt("question", CONTEXT), null, "NOT_A_CATEGORY", null))
                .isInstanceOf(DatiException.class);

        verifyNoInteractions(qaLogDAO);
    }

    @Test
    @DisplayName("report edits an existing OPEN row in place after locking and refreshing its cached state")
    void reportUpdatesExistingOpenRowInPlace() {
        McpQaLogPO existing = existingRow("log-1", ANSWER_ID, McpQaTriageStatus.OPEN);
        when(qaLogDAO.findBySourceMessageId(ANSWER_ID)).thenReturn(Optional.of(existing));
        when(qaLogDAO.lockById("log-1")).thenReturn(Optional.of(existing));
        when(persistence.contains(existing)).thenReturn(true);

        service.report(prompt("Updated question", CONTEXT), answer("new answer"),
                "MISSING_KNOWLEDGE", "Missing workshop dictionary");

        verify(qaLogDAO).lockById("log-1");
        verify(persistence).refresh(existing, LockModeType.PESSIMISTIC_WRITE);
        ArgumentCaptor<McpQaLogPO> captor = ArgumentCaptor.forClass(McpQaLogPO.class);
        verify(qaLogDAO).save(captor.capture());
        assertThat(captor.getValue()).isSameAs(existing);
        assertThat(existing.getId()).isEqualTo("log-1");
        assertThat(existing.getServiceId()).isEqualTo(SERVICE_ID);
        assertThat(existing.getQuestion()).isEqualTo("Updated question");
        assertThat(existing.getSourceCategory()).isEqualTo("MISSING_KNOWLEDGE");
        assertThat(existing.getKnowledgeGaps()).isEqualTo("Missing workshop dictionary");
        assertThat(existing.getTriageStatus()).isEqualTo(McpQaTriageStatus.OPEN);
        assertThat(existing.getSourceMessageId()).isEqualTo(ANSWER_ID);
        assertThat(existing.getSourceType()).isEqualTo(McpQaSourceType.CHAT_FEEDBACK);
    }

    @Test
    @DisplayName("report reopens an existing WITHDRAWN row when the user actively reports again")
    void reportReopensWithdrawnRow() {
        McpQaLogPO existing = existingRow("log-1", ANSWER_ID, McpQaTriageStatus.WITHDRAWN);
        when(qaLogDAO.findBySourceMessageId(ANSWER_ID)).thenReturn(Optional.of(existing));
        when(qaLogDAO.lockById("log-1")).thenReturn(Optional.of(existing));

        service.report(prompt("Reported again", CONTEXT), answer("answer"),
                "WRONG_ANSWER", "Still wrong");

        assertThat(existing.getTriageStatus()).isEqualTo(McpQaTriageStatus.OPEN);
        assertThat(existing.getSourceCategory()).isEqualTo("WRONG_ANSWER");
        assertThat(existing.getQuestion()).isEqualTo("Reported again");
        verify(qaLogDAO).save(existing);
    }

    @Test
    @DisplayName("report never overwrites IGNORED or RESOLVED rows")
    void reportDoesNotOverwriteTerminalTriageRows() {
        for (McpQaTriageStatus frozen : List.of(McpQaTriageStatus.IGNORED, McpQaTriageStatus.RESOLVED)) {
            String replyId = "reply-" + frozen.name();
            McpQaLogPO existing = existingRow("log-" + frozen.name(), replyId, frozen);
            when(qaLogDAO.findBySourceMessageId(replyId)).thenReturn(Optional.of(existing));
            when(qaLogDAO.lockById(existing.getId())).thenReturn(Optional.of(existing));

            service.report(prompt("New question", CONTEXT), answer(replyId, "new answer"),
                    "OTHER", "new note");

            assertThat(existing.getQuestion()).isEqualTo("old question");
            assertThat(existing.getAnswerSummary()).isEqualTo("old summary");
            assertThat(existing.getSourceCategory()).isNull();
            assertThat(existing.getTriageStatus()).isEqualTo(frozen);
        }
        verify(qaLogDAO, never()).save(any(McpQaLogPO.class));
    }

    @Test
    @DisplayName("report refreshes a managed row before deciding so a stale cache cannot overwrite a newly ignored row")
    void reportSkipsWhenRefreshedRowIsIgnored() {
        McpQaLogPO cached = existingRow("log-1", ANSWER_ID, McpQaTriageStatus.OPEN);
        when(qaLogDAO.findBySourceMessageId(ANSWER_ID)).thenReturn(Optional.of(cached));
        when(qaLogDAO.lockById("log-1")).thenReturn(Optional.of(cached));
        when(persistence.contains(cached)).thenReturn(true);
        doAnswer(invocation -> {
            cached.setTriageStatus(McpQaTriageStatus.IGNORED);
            return null;
        }).when(persistence).refresh(cached, LockModeType.PESSIMISTIC_WRITE);

        service.report(prompt("New question", CONTEXT), answer("answer"), "WRONG_ANSWER", "note");

        verify(persistence).refresh(cached, LockModeType.PESSIMISTIC_WRITE);
        assertThat(cached.getTriageStatus()).isEqualTo(McpQaTriageStatus.IGNORED);
        assertThat(cached.getQuestion()).isEqualTo("old question");
        verify(qaLogDAO, never()).save(any(McpQaLogPO.class));
    }

    @Test
    @DisplayName("report refreshes a managed row before deciding so a stale ignored cache does not block an open row")
    void reportEditsWhenRefreshedRowIsOpen() {
        McpQaLogPO cached = existingRow("log-1", ANSWER_ID, McpQaTriageStatus.IGNORED);
        when(qaLogDAO.findBySourceMessageId(ANSWER_ID)).thenReturn(Optional.of(cached));
        when(qaLogDAO.lockById("log-1")).thenReturn(Optional.of(cached));
        when(persistence.contains(cached)).thenReturn(true);
        doAnswer(invocation -> {
            cached.setTriageStatus(McpQaTriageStatus.OPEN);
            return null;
        }).when(persistence).refresh(cached, LockModeType.PESSIMISTIC_WRITE);

        service.report(prompt("Fresh question", CONTEXT), answer("answer"), "WRONG_ANSWER", "fresh note");

        verify(persistence).refresh(cached, LockModeType.PESSIMISTIC_WRITE);
        assertThat(cached.getTriageStatus()).isEqualTo(McpQaTriageStatus.OPEN);
        assertThat(cached.getQuestion()).isEqualTo("Fresh question");
        assertThat(cached.getSourceCategory()).isEqualTo("WRONG_ANSWER");
        verify(qaLogDAO).save(cached);
    }

    @Test
    @DisplayName("report keeps an expired OPEN row redacted while updating classification and non-sensitive metadata")
    void reportKeepsExpiredOpenRowRedacted() {
        McpQaLogPO existing = existingRow("log-1", ANSWER_ID, McpQaTriageStatus.OPEN,
                Instant.now().minus(RETENTION_DAYS + 1L, ChronoUnit.DAYS));
        existing.setQuestion(McpQaLogService.REDACTED_PLACEHOLDER);
        existing.setAnswerSummary(McpQaLogService.REDACTED_PLACEHOLDER);
        existing.setKnowledgeGaps(null);
        when(qaLogDAO.findBySourceMessageId(ANSWER_ID)).thenReturn(Optional.of(existing));
        when(qaLogDAO.lockById("log-1")).thenReturn(Optional.of(existing));

        service.report(prompt("SECRET_OLDER_QUESTION", CONTEXT), answer("answer", result("Yield", "yield", 2, 12)),
                "WRONG_ANSWER", "SECRET_USER_DESCRIPTION");

        assertThat(existing.getQuestion()).isEqualTo(McpQaLogService.REDACTED_PLACEHOLDER);
        assertThat(existing.getAnswerSummary()).isEqualTo(McpQaLogService.REDACTED_PLACEHOLDER);
        assertThat(existing.getKnowledgeGaps()).isNull();
        assertThat(existing.getSourceCategory()).isEqualTo("WRONG_ANSWER");
        assertThat(existing.getSnapshotVersion()).isEqualTo(12);
        assertThat(existing.getOutcome()).isEqualTo("answered");
        assertThat(existing.getTriageStatus()).isEqualTo(McpQaTriageStatus.OPEN);
        verify(qaLogDAO).save(existing);
    }

    @Test
    @DisplayName("report redacts an expired OPEN row that still holds free text instead of restoring the body")
    void reportRedactsExpiredUnredactedOpenRow() {
        McpQaLogPO existing = existingRow("log-1", ANSWER_ID, McpQaTriageStatus.OPEN,
                Instant.now().minus(RETENTION_DAYS + 1L, ChronoUnit.DAYS));
        existing.setKnowledgeGaps("old sensitive description");
        when(qaLogDAO.findBySourceMessageId(ANSWER_ID)).thenReturn(Optional.of(existing));
        when(qaLogDAO.lockById("log-1")).thenReturn(Optional.of(existing));

        service.report(prompt("SECRET_NEW_QUESTION", CONTEXT), answer("answer"),
                "QUERY_FAILED", "SECRET_NEW_DESCRIPTION");

        assertThat(existing.getQuestion()).isEqualTo(McpQaLogService.REDACTED_PLACEHOLDER);
        assertThat(existing.getAnswerSummary()).isEqualTo(McpQaLogService.REDACTED_PLACEHOLDER);
        assertThat(existing.getKnowledgeGaps()).isNull();
        assertThat(existing.getSourceCategory()).isEqualTo("QUERY_FAILED");
        assertThat(existing.getTriageStatus()).isEqualTo(McpQaTriageStatus.OPEN);
        verify(qaLogDAO).save(existing);
    }

    @Test
    @DisplayName("report reopens an expired WITHDRAWN row without restoring its redacted body")
    void reportReopensExpiredWithdrawnRowRedacted() {
        McpQaLogPO existing = existingRow("log-1", ANSWER_ID, McpQaTriageStatus.WITHDRAWN,
                Instant.now().minus(RETENTION_DAYS + 1L, ChronoUnit.DAYS));
        existing.setQuestion(McpQaLogService.REDACTED_PLACEHOLDER);
        existing.setAnswerSummary(McpQaLogService.REDACTED_PLACEHOLDER);
        existing.setKnowledgeGaps(null);
        when(qaLogDAO.findBySourceMessageId(ANSWER_ID)).thenReturn(Optional.of(existing));
        when(qaLogDAO.lockById("log-1")).thenReturn(Optional.of(existing));

        service.report(prompt("SECRET_REOPEN_QUESTION", CONTEXT), answer("answer"),
                "MISSING_KNOWLEDGE", "SECRET_REOPEN_DESCRIPTION");

        assertThat(existing.getTriageStatus()).isEqualTo(McpQaTriageStatus.OPEN);
        assertThat(existing.getQuestion()).isEqualTo(McpQaLogService.REDACTED_PLACEHOLDER);
        assertThat(existing.getAnswerSummary()).isEqualTo(McpQaLogService.REDACTED_PLACEHOLDER);
        assertThat(existing.getKnowledgeGaps()).isNull();
        assertThat(existing.getSourceCategory()).isEqualTo("MISSING_KNOWLEDGE");
        verify(qaLogDAO).save(existing);
    }

    @Test
    @DisplayName("report keeps a recent row editable when the user question equals the redaction placeholder")
    void reportKeepsRecentRowWithPlaceholderTextEditable() {
        McpQaLogPO existing = existingRow("log-1", ANSWER_ID, McpQaTriageStatus.OPEN,
                Instant.now().minus(RETENTION_DAYS - 1L, ChronoUnit.DAYS));
        existing.setQuestion(McpQaLogService.REDACTED_PLACEHOLDER);
        when(qaLogDAO.findBySourceMessageId(ANSWER_ID)).thenReturn(Optional.of(existing));
        when(qaLogDAO.lockById("log-1")).thenReturn(Optional.of(existing));

        service.report(prompt("Updated question", CONTEXT), answer("answer"),
                "WRONG_ANSWER", "Updated description");

        assertThat(existing.getQuestion()).isEqualTo("Updated question");
        assertThat(existing.getKnowledgeGaps()).isEqualTo("Updated description");
        assertThat(existing.getSourceCategory()).isEqualTo("WRONG_ANSWER");
        assertThat(existing.getAnswerSummary()).isNotEqualTo(McpQaLogService.REDACTED_PLACEHOLDER);
        verify(qaLogDAO).save(existing);
    }

    @Test
    @DisplayName("withdraw changes an existing OPEN row to WITHDRAWN after locking and refreshing it")
    void withdrawMarksOpenRowWithdrawn() {
        McpQaLogPO existing = existingRow("log-1", ANSWER_ID, McpQaTriageStatus.OPEN);
        when(qaLogDAO.findBySourceMessageId(ANSWER_ID)).thenReturn(Optional.of(existing));
        when(qaLogDAO.lockById("log-1")).thenReturn(Optional.of(existing));
        when(persistence.contains(existing)).thenReturn(true);

        service.withdraw(ANSWER_ID);

        verify(qaLogDAO).lockById("log-1");
        verify(persistence).refresh(existing, LockModeType.PESSIMISTIC_WRITE);
        assertThat(existing.getTriageStatus()).isEqualTo(McpQaTriageStatus.WITHDRAWN);
        verify(qaLogDAO).save(existing);
    }

    @Test
    @DisplayName("withdraw does not create a row when the reply has no QA log")
    void withdrawWithoutRecordDoesNothing() {
        when(qaLogDAO.findBySourceMessageId("missing")).thenReturn(Optional.empty());

        service.withdraw("missing");

        verify(qaLogDAO, never()).lockById(any());
        verify(qaLogDAO, never()).save(any(McpQaLogPO.class));
    }

    @Test
    @DisplayName("withdraw leaves non-OPEN rows unchanged")
    void withdrawIgnoresNonOpenRows() {
        for (McpQaTriageStatus status : List.of(
                McpQaTriageStatus.IGNORED, McpQaTriageStatus.RESOLVED, McpQaTriageStatus.WITHDRAWN)) {
            String replyId = "reply-" + status.name();
            McpQaLogPO existing = existingRow("log-" + status.name(), replyId, status);
            when(qaLogDAO.findBySourceMessageId(replyId)).thenReturn(Optional.of(existing));
            when(qaLogDAO.lockById(existing.getId())).thenReturn(Optional.of(existing));

            service.withdraw(replyId);

            assertThat(existing.getTriageStatus()).isEqualTo(status);
        }
        verify(qaLogDAO, never()).save(any(McpQaLogPO.class));
    }

    private McpQaLogPO savedRow() {
        ArgumentCaptor<McpQaLogPO> captor = ArgumentCaptor.forClass(McpQaLogPO.class);
        verify(qaLogDAO).save(captor.capture());
        return captor.getValue();
    }

    private static AssistantMessagePO prompt(String content, String context) {
        return prompt(PROMPT_ID, content, context);
    }

    private static AssistantMessagePO prompt(String id, String content, String context) {
        AssistantMessagePO prompt = new AssistantMessagePO();
        prompt.setId(id);
        prompt.setRole("user");
        prompt.setContent(content);
        prompt.setContext(context);
        return prompt;
    }

    private static AssistantMessagePO answer(String content, QueryResult... results) {
        return answer(ANSWER_ID, content, results);
    }

    private static AssistantMessagePO answer(String id, String content, QueryResult... results) {
        AssistantMessagePO answer = new AssistantMessagePO();
        answer.setId(id);
        answer.setRole("assistant");
        answer.setContent(content);
        answer.setArtifacts(artifacts(results));
        return answer;
    }

    private static AssistantArtifacts.Persisted artifacts(QueryResult... results) {
        AssistantArtifacts base = new AssistantArtifacts(
                List.of(new Source("metric", "m-1", "FPY", "sub-1")),
                List.of(results),
                List.of());
        AssistantTrace trace = new AssistantTrace(
                "secret reasoning should not be stored",
                List.of(new AssistantTrace.Tool("tool-1", "run_query", "{\"sql\":\"select secret\"}",
                        AssistantTrace.Status.succeeded, "raw tool output", 12, null)),
                AssistantTrace.Completion.timeout);
        return base.persisted(trace, new ReadScope(Set.of(SERVICE_ID), Set.of("sub-1")));
    }

    private static QueryResult result(String name, String code, Integer revision, Integer serviceVersion) {
        return result(name, code, revision, serviceVersion, Map.of(), List.of());
    }

    private static QueryResult result(String name, String code, Integer revision, Integer serviceVersion,
                                      Map<String, Object> filters, List<List<Object>> rows) {
        MetricEvidence evidence = new MetricEvidence(name, code, revision, serviceVersion,
                "Asia/Shanghai", null, List.of("workshop"), filters);
        return new QueryResult(List.of("yield"), rows, false, true, evidence);
    }

    private static McpQaLogPO existingRow(String id, String sourceMessageId, McpQaTriageStatus status) {
        return existingRow(id, sourceMessageId, status, Instant.now());
    }

    private static McpQaLogPO existingRow(String id, String sourceMessageId, McpQaTriageStatus status,
                                          Instant createdAt) {
        McpQaLogPO row = new McpQaLogPO();
        row.setId(id);
        row.setServiceId("old-svc");
        row.setSourceType(McpQaSourceType.CHAT_FEEDBACK);
        row.setSourceMessageId(sourceMessageId);
        row.setQuestion("old question");
        row.setAnswerSummary("old summary");
        row.setTriageStatus(status);
        row.setCreatedAt(createdAt);
        return row;
    }
}
