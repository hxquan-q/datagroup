package com.dati;

import com.dati.common.JsonUtils;
import com.dati.mcp.domain.model.McpQaSourceType;
import com.dati.mcp.domain.model.McpQaTriageStatus;
import com.dati.mcp.domain.service.McpQaLogService;
import com.dati.mcp.repository.dao.McpQaLogDAO;
import com.dati.mcp.repository.po.McpQaLogPO;
import com.dati.semantic.domain.model.AssistantArtifacts;
import com.dati.semantic.domain.model.AssistantArtifacts.MetricEvidence;
import com.dati.semantic.domain.model.AssistantArtifacts.QueryResult;
import com.dati.semantic.domain.service.AssistantGapLogService;
import com.dati.semantic.repository.po.AssistantMessagePO;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:assistant-gap-retention;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "dati.mcp.qa-log.retention-days=23"
})
@ActiveProfiles("test")
@Transactional
@DisplayName("Assistant gap log retention, redaction, and active re-report integration tests")
class AssistantGapRetentionIntegrationTest {

    private static final String SERVICE_ID = "svc-retention";
    private static final String CONTEXT = "{\"mcp_service_id\":\"svc-retention\"}";

    @Autowired
    private AssistantGapLogService gapLogs;
    @Autowired
    private McpQaLogService qaLogService;
    @Autowired
    private McpQaLogDAO qaLogDAO;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private EntityManager persistence;
    @Value("${dati.mcp.qa-log.retention-days}")
    private int retentionDays;

    @Test
    @DisplayName("cleanup redacts an expired OPEN row and an active re-report cannot restore its sensitive body")
    void expiredOpenRowStaysRedactedOnReReport() {
        String promptId = "retention-prompt-1";
        String question = "SECRET_QUESTION_ORIGINAL";
        String description = "SECRET_DESCRIPTION_ORIGINAL";
        gapLogs.report(prompt(promptId, question), null, "QUERY_FAILED", description);

        McpQaLogPO created = qaLogDAO.findBySourceMessageId(promptId).orElseThrow();
        assertThat(created.getTriageStatus()).isEqualTo(McpQaTriageStatus.OPEN);
        assertThat(created.getSnapshotVersion()).isNull();

        ageRow(created.getId(), retentionDays + 5L);
        qaLogService.cleanupExpiredData();

        McpQaLogPO redacted = qaLogDAO.findById(created.getId()).orElseThrow();
        assertThat(redacted.getQuestion()).isEqualTo(McpQaLogService.REDACTED_PLACEHOLDER);
        assertThat(redacted.getAnswerSummary()).isEqualTo(McpQaLogService.REDACTED_PLACEHOLDER);
        assertThat(redacted.getKnowledgeGaps()).isNull();
        assertThat(redacted.getClientIp()).isNull();
        assertThat(redacted.getPeerIp()).isNull();
        assertThat(redacted.getUserAgent()).isNull();
        assertThat(redacted.getTriageStatus()).isEqualTo(McpQaTriageStatus.OPEN);
        assertThat(redacted.getSourceCategory()).isEqualTo("QUERY_FAILED");

        gapLogs.report(prompt(promptId, question), null, "WRONG_ANSWER", description);

        McpQaLogPO after = qaLogDAO.findBySourceMessageId(promptId).orElseThrow();
        assertThat(after.getId()).isEqualTo(created.getId());
        assertThat(rowCount(promptId)).isEqualTo(1L);
        assertThat(after.getQuestion()).isEqualTo(McpQaLogService.REDACTED_PLACEHOLDER)
                .doesNotContain(question);
        assertThat(after.getAnswerSummary()).isEqualTo(McpQaLogService.REDACTED_PLACEHOLDER)
                .doesNotContain(description);
        assertThat(after.getKnowledgeGaps()).isNull();
        assertThat(after.getTriageStatus()).isEqualTo(McpQaTriageStatus.OPEN);
        assertThat(after.getSourceCategory()).isEqualTo("WRONG_ANSWER");
        assertThat(after.getSourceType()).isEqualTo(McpQaSourceType.CHAT_FEEDBACK);
        assertThat(after.getSnapshotVersion()).isNull();
    }

    @Test
    @DisplayName("a redacted row withdrawn after cleanup reopens on active report while staying redacted")
    void withdrawnRedactedRowReopensRedacted() {
        String promptId = "retention-prompt-2";
        String question = "SECRET_QUESTION_WITHDRAWN";
        String description = "SECRET_DESCRIPTION_WITHDRAWN";
        gapLogs.report(prompt(promptId, question), null, "QUERY_FAILED", description);
        String rowId = qaLogDAO.findBySourceMessageId(promptId).orElseThrow().getId();

        ageRow(rowId, retentionDays + 5L);
        qaLogService.cleanupExpiredData();
        gapLogs.withdraw(promptId);

        McpQaLogPO withdrawn = qaLogDAO.findById(rowId).orElseThrow();
        assertThat(withdrawn.getTriageStatus()).isEqualTo(McpQaTriageStatus.WITHDRAWN);
        assertThat(withdrawn.getQuestion()).isEqualTo(McpQaLogService.REDACTED_PLACEHOLDER);
        assertThat(withdrawn.getAnswerSummary()).isEqualTo(McpQaLogService.REDACTED_PLACEHOLDER);
        assertThat(withdrawn.getKnowledgeGaps()).isNull();

        gapLogs.report(prompt(promptId, question), null, "MISSING_KNOWLEDGE", description);

        McpQaLogPO reopened = qaLogDAO.findById(rowId).orElseThrow();
        assertThat(reopened.getTriageStatus()).isEqualTo(McpQaTriageStatus.OPEN);
        assertThat(reopened.getQuestion()).isEqualTo(McpQaLogService.REDACTED_PLACEHOLDER);
        assertThat(reopened.getAnswerSummary()).isEqualTo(McpQaLogService.REDACTED_PLACEHOLDER);
        assertThat(reopened.getKnowledgeGaps()).isNull();
        assertThat(reopened.getSourceCategory()).isEqualTo("MISSING_KNOWLEDGE");
        assertThat(reopened.getCreatedAt()).isBefore(Instant.now().minus(retentionDays, ChronoUnit.DAYS));
        assertThat(rowCount(promptId)).isEqualTo(1L);
    }

    @Test
    @DisplayName("a fresh row whose user-provided question equals the redaction placeholder stays editable")
    void freshRowWithPlaceholderTextRemainsEditable() {
        String promptId = "retention-prompt-3";
        gapLogs.report(prompt(promptId, McpQaLogService.REDACTED_PLACEHOLDER), null, "OTHER", "first note");

        gapLogs.report(prompt(promptId, "Updated question"), null, "WRONG_ANSWER", "updated note");

        McpQaLogPO row = qaLogDAO.findBySourceMessageId(promptId).orElseThrow();
        assertThat(row.getQuestion()).isEqualTo("Updated question");
        assertThat(row.getKnowledgeGaps()).isEqualTo("updated note");
        assertThat(row.getSourceCategory()).isEqualTo("WRONG_ANSWER");
        assertThat(row.getAnswerSummary()).isNotEqualTo(McpQaLogService.REDACTED_PLACEHOLDER);
        assertThat(JsonUtils.toMap(row.getAnswerSummary()))
                .containsOnlyKeys("category")
                .containsEntry("category", "WRONG_ANSWER");
    }

    @Test
    @DisplayName("summary keeps only category and metric evidence while description lives once in knowledge_gaps")
    void summaryIsMinimalAndKeepsEvidenceVersion() {
        String promptId = "retention-prompt-4";
        String answerId = "retention-answer-4";
        AssistantMessagePO prompt = prompt(promptId, "SECRET_QUESTION_SUMMARY");
        AssistantMessagePO answer = answer(answerId,
                new QueryResult(
                        List.of("yield"),
                        List.<List<Object>>of(List.<Object>of("SECRET_ROW_VALUE")),
                        false,
                        true,
                        new MetricEvidence("First Pass Yield", "fpy", 7, 19, "Asia/Shanghai", null,
                                List.of("workshop"), Map.<String, Object>of("workshop", "SECRET_FILTER_VALUE"))));

        gapLogs.report(prompt, answer, "WRONG_ANSWER", "SECRET_DESCRIPTION_SUMMARY");

        McpQaLogPO row = qaLogDAO.findBySourceMessageId(answerId).orElseThrow();
        assertThat(row.getSnapshotVersion()).isEqualTo(19);
        assertThat(row.getKnowledgeGaps()).isEqualTo("SECRET_DESCRIPTION_SUMMARY");
        assertThat(row.getAnswerSummary())
                .doesNotContain("SECRET_DESCRIPTION_SUMMARY", "SECRET_ANSWER_TEXT",
                        "SECRET_ROW_VALUE", "SECRET_FILTER_VALUE")
                .contains("\"category\":\"WRONG_ANSWER\"")
                .contains("\"code\":\"fpy\"");
        Map<String, Object> summary = JsonUtils.toMap(row.getAnswerSummary());
        assertThat(summary).containsOnlyKeys("category", "metrics")
                .containsEntry("category", "WRONG_ANSWER");
        assertThat(summary.get("metrics")).isEqualTo(List.of(
                Map.of("name", "First Pass Yield", "code", "fpy", "revision", 7)));
    }

    private void ageRow(String id, long days) {
        Instant past = Instant.now().minus(days, ChronoUnit.DAYS);
        jdbc.update("update mcp_qa_log set created_at = ?, updated_at = ? where id = ?",
                Timestamp.from(past), Timestamp.from(past), id);
        persistence.clear();
    }

    private long rowCount(String sourceMessageId) {
        Long count = jdbc.queryForObject(
                "select count(*) from mcp_qa_log where source_message_id = ?", Long.class, sourceMessageId);
        return count == null ? 0L : count;
    }

    private static AssistantMessagePO prompt(String id, String content) {
        AssistantMessagePO prompt = new AssistantMessagePO();
        prompt.setId(id);
        prompt.setRole("user");
        prompt.setContent(content);
        prompt.setContext(CONTEXT);
        return prompt;
    }

    private static AssistantMessagePO answer(String id, QueryResult... results) {
        AssistantMessagePO answer = new AssistantMessagePO();
        answer.setId(id);
        answer.setRole("assistant");
        answer.setContent("SECRET_ANSWER_TEXT");
        answer.setArtifacts(new AssistantArtifacts(List.of(), List.of(results), List.of()).persisted());
        return answer;
    }
}
