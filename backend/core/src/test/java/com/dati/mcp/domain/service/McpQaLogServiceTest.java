package com.dati.mcp.domain.service;

import com.dati.mcp.domain.model.McpQaTriageStatus;
import com.dati.mcp.domain.model.param.ReportQuerySessionArgs;
import com.dati.mcp.repository.dao.McpQaLogDAO;
import com.dati.mcp.repository.po.McpQaLogPO;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.service.PermissionService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.test.context.ActiveProfiles;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DataJpaTest
@ActiveProfiles("test")
@DisplayName("McpQaLogService query, initial triage status, and retention tests")
class McpQaLogServiceTest {

    private static final String SERVICE_A = "svc-qa-a";
    private static final String SERVICE_B = "svc-qa-b";
    private static final PageRequest NEWEST_FIRST = PageRequest.of(0, 20, Sort.by(Sort.Direction.DESC, "createdAt"));

    @Autowired
    private McpQaLogDAO qaLogDAO;

    @Autowired
    private EntityManager entityManager;

    private PermissionService permissionService;
    private McpQaLogService service;

    @BeforeEach
    void setUp() {
        permissionService = mock(PermissionService.class);
        when(permissionService.canMcpService(SERVICE_A, Permission.EDIT)).thenReturn(true);
        when(permissionService.canMcpService(SERVICE_B, Permission.EDIT)).thenReturn(true);
        service = new McpQaLogService(qaLogDAO, permissionService, 90);
    }

    private McpQaLogPO saveAt(String serviceId, String clientApp, String question, String answer,
                              String outcome, String gaps, Instant createdAt) {
        McpQaLogPO saved = service.record(serviceId, 1, "10.0.0.1", "10.0.0.2", clientApp, null, "Agent/1.0",
            new ReportQuerySessionArgs(question, answer, clientApp, outcome, gaps));
        entityManager.createQuery("update McpQaLogPO l set l.createdAt = :ts where l.id = :id")
            .setParameter("ts", createdAt)
            .setParameter("id", saved.getId())
            .executeUpdate();
        entityManager.clear();
        return qaLogDAO.findById(saved.getId()).orElseThrow();
    }

    @Test
    @DisplayName("list escapes LIKE wildcards % and _ so they match literally across question, answer, and gaps")
    void keywordEscapesLikeWildcards() {
        saveAt(SERVICE_A, "WorkBuddy", "50%_line yield", "Normal summary", "answered", null,
            Instant.parse("2026-12-10T01:00:00Z"));
        saveAt(SERVICE_A, "WorkBuddy", "5000Xline yield", "Normal summary", "answered", null,
            Instant.parse("2026-12-10T02:00:00Z"));
        saveAt(SERVICE_B, "WorkBuddy", "50%_line yield", "Other service", "answered", null,
            Instant.parse("2026-12-10T03:00:00Z"));

        Page<McpQaLogPO> result = service.list(SERVICE_A, "50%_", null, null, null, null, null, null, NEWEST_FIRST);

        verify(permissionService).requireMcpService(SERVICE_A, Permission.VIEW);
        assertThat(result.getContent()).extracting(McpQaLogPO::getQuestion)
            .containsExactly("50%_line yield");
    }

    @Test
    @DisplayName("hasGaps=true filters non-blank gaps; hasGaps=false leaves the filter off")
    void hasGapsFiltering() {
        saveAt(SERVICE_A, "Cursor", "Q1", "A1", "answered", "missing enum code 3",
            Instant.parse("2026-12-10T01:00:00Z"));
        saveAt(SERVICE_A, "Cursor", "Q2", "A2", "answered", "   ",
            Instant.parse("2026-12-10T02:00:00Z"));
        saveAt(SERVICE_A, "Cursor", "Q3", "A3", "partial", null,
            Instant.parse("2026-12-10T03:00:00Z"));

        Page<McpQaLogPO> onlyGaps = service.list(SERVICE_A, null, null, null, true, null, null, null, NEWEST_FIRST);
        assertThat(onlyGaps.getContent()).extracting(McpQaLogPO::getQuestion).containsExactly("Q1");

        Page<McpQaLogPO> gapsDisabled = service.list(SERVICE_A, null, null, null, false, null, null, null, NEWEST_FIRST);
        assertThat(gapsDisabled.getContent()).extracting(McpQaLogPO::getQuestion)
            .containsExactly("Q3", "Q2", "Q1");
    }

    @Test
    @DisplayName("from, to, clientApp, and outcome filters combine inclusively on timestamp bounds")
    void timeWindowAndAppOutcomeFilters() {
        saveAt(SERVICE_A, "WorkBuddy", "early", "A", "answered", null, Instant.parse("2026-12-01T00:00:00Z"));
        saveAt(SERVICE_A, "WorkBuddy", "in-range", "A", "partial", null, Instant.parse("2026-12-10T00:00:00Z"));
        saveAt(SERVICE_A, "Cursor", "other-app", "A", "partial", null, Instant.parse("2026-12-10T00:00:00Z"));
        saveAt(SERVICE_A, "WorkBuddy", "late", "A", "partial", null, Instant.parse("2026-12-20T00:00:00Z"));

        Page<McpQaLogPO> fromOnly = service.list(SERVICE_A, null, "WorkBuddy", "partial", null, null,
            Instant.parse("2026-12-10T00:00:00Z"), null, NEWEST_FIRST);
        assertThat(fromOnly.getContent()).extracting(McpQaLogPO::getQuestion)
            .containsExactly("late", "in-range");

        Page<McpQaLogPO> bounded = service.list(SERVICE_A, null, "WorkBuddy", "partial", null, null,
            Instant.parse("2026-12-10T00:00:00Z"), Instant.parse("2026-12-15T00:00:00Z"), NEWEST_FIRST);
        assertThat(bounded.getContent()).extracting(McpQaLogPO::getQuestion)
            .containsExactly("in-range");
    }

    @Test
    @DisplayName("record sets NONE for normal answered turns without gaps and OPEN for gaps or non-answered outcomes")
    void initialTriageStatusFollowsGapAndOutcomeRules() {
        McpQaLogPO normal = saveAt(SERVICE_A, "Cursor", "normal Q", "normal A", "answered", null,
            Instant.parse("2026-12-10T01:00:00Z"));
        McpQaLogPO withGap = saveAt(SERVICE_A, "Cursor", "gap Q", "gap A", "answered", "enum 3 undefined",
            Instant.parse("2026-12-10T02:00:00Z"));
        McpQaLogPO partial = saveAt(SERVICE_A, "Cursor", "partial Q", "partial A", "partial", null,
            Instant.parse("2026-12-10T03:00:00Z"));

        assertThat(normal.getTriageStatus()).isEqualTo(McpQaTriageStatus.NONE);
        assertThat(withGap.getTriageStatus()).isEqualTo(McpQaTriageStatus.OPEN);
        assertThat(partial.getTriageStatus()).isEqualTo(McpQaTriageStatus.OPEN);

        Page<McpQaLogPO> openPage = service.list(SERVICE_A, null, null, null, null, McpQaTriageStatus.OPEN,
            null, null, NEWEST_FIRST);
        assertThat(openPage.getContent()).extracting(McpQaLogPO::getQuestion)
            .containsExactly("partial Q", "gap Q");
    }

    @Test
    @DisplayName("cleanupExpiredData deletes expired NONE/RESOLVED/IGNORED/WITHDRAWN rows and redacts expired OPEN rows instead of deleting them")
    void cleanupProtectsOpenRowsAndDeletesTerminalRows() {
        Instant expired = Instant.now().minus(120, ChronoUnit.DAYS);
        Instant recent = Instant.now().minus(5, ChronoUnit.DAYS);

        McpQaLogPO expiredNone = saveAt(SERVICE_A, "Cursor", "old normal", "ans", "answered", null, expired);
        McpQaLogPO expiredOpen = saveAt(SERVICE_A, "Cursor", "secret user question", "secret answer", "partial",
            "missing enum 3 in table_a", expired);
        McpQaLogPO expiredResolved = saveAt(SERVICE_A, "Cursor", "old resolved", "ans", "partial", "gap", expired);
        expiredResolved.setTriageStatus(McpQaTriageStatus.RESOLVED);
        qaLogDAO.saveAndFlush(expiredResolved);
        McpQaLogPO expiredWithdrawn = saveAt(SERVICE_A, "Cursor", "old withdrawn", "ans", "partial", "gap", expired);
        expiredWithdrawn.setTriageStatus(McpQaTriageStatus.WITHDRAWN);
        qaLogDAO.saveAndFlush(expiredWithdrawn);
        McpQaLogPO recentOpen = saveAt(SERVICE_A, "Cursor", "fresh gap", "ans", "partial", "gap", recent);
        assertThat(expiredOpen.getPeerIp()).isEqualTo("10.0.0.2");
        entityManager.clear();

        int deleted = service.cleanupExpiredData();

        assertThat(deleted).isEqualTo(3);
        assertThat(qaLogDAO.findById(expiredNone.getId())).isEmpty();
        assertThat(qaLogDAO.findById(expiredResolved.getId())).isEmpty();
        assertThat(qaLogDAO.findById(expiredWithdrawn.getId())).isEmpty();
        assertThat(qaLogDAO.findById(recentOpen.getId())).isPresent();

        McpQaLogPO redacted = qaLogDAO.findById(expiredOpen.getId()).orElseThrow();
        assertThat(redacted.getTriageStatus()).isEqualTo(McpQaTriageStatus.OPEN);
        assertThat(redacted.getQuestion()).isEqualTo(McpQaLogService.REDACTED_PLACEHOLDER);
        assertThat(redacted.getAnswerSummary()).isEqualTo(McpQaLogService.REDACTED_PLACEHOLDER);
        assertThat(redacted.getClientIp()).isNull();
        assertThat(redacted.getPeerIp()).isNull();
        assertThat(redacted.getUserAgent()).isNull();
        assertThat(redacted.getKnowledgeGaps()).isNull();
    }

    @Test
    @DisplayName("list hides CHAT_FEEDBACK rows from users who only have VIEW permission on the service")
    void viewOnlyUsersCannotSeeChatFeedback() {
        McpQaLogPO mcpRow = saveAt(SERVICE_A, "Cursor", "mcp Q", "mcp A", "partial", "gap",
            Instant.parse("2026-12-10T01:00:00Z"));
        McpQaLogPO chatRow = saveAt(SERVICE_A, "XIAOAI Chat", "chat Q", "Chat feedback: metric", "partial", "gap",
            Instant.parse("2026-12-10T02:00:00Z"));
        chatRow.setSourceType(com.dati.mcp.domain.model.McpQaSourceType.CHAT_FEEDBACK);
        qaLogDAO.saveAndFlush(chatRow);
        entityManager.clear();

        when(permissionService.canMcpService(SERVICE_A, Permission.EDIT)).thenReturn(false);
        Page<McpQaLogPO> viewOnly = service.list(SERVICE_A, null, null, null, null, null, null, null, NEWEST_FIRST);
        assertThat(viewOnly.getContent()).extracting(McpQaLogPO::getId).containsExactly(mcpRow.getId());

        when(permissionService.canMcpService(SERVICE_A, Permission.EDIT)).thenReturn(true);
        Page<McpQaLogPO> editor = service.list(SERVICE_A, null, null, null, null, null, null, null, NEWEST_FIRST);
        assertThat(editor.getContent()).extracting(McpQaLogPO::getId).containsExactly(chatRow.getId(), mcpRow.getId());
    }

    @Test
    @DisplayName("record stores the client version and drops NUL characters from text columns")
    void storesClientVersionAndRemovesNulCharacters() {
        McpQaLogPO saved = service.record(SERVICE_A, 1, "10.0.0.1\0", "10.0.0.2", "Claude Code\0",
            "2.1.7-" + "v".repeat(80), "Claude-Code/2.1.7",
            new ReportQuerySessionArgs("Q\0uestion", "Ans\0wer", "Claude Code", "answered", "ga\0p"));
        entityManager.clear();

        McpQaLogPO row = qaLogDAO.findById(saved.getId()).orElseThrow();
        assertThat(row.getClientIp()).isEqualTo("10.0.0.1");
        assertThat(row.getClientApp()).isEqualTo("Claude Code");
        assertThat(row.getClientVersion()).isEqualTo("2.1.7-" + "v".repeat(58));
        assertThat(row.getQuestion()).isEqualTo("Question");
        assertThat(row.getAnswerSummary()).isEqualTo("Answer");
        assertThat(row.getKnowledgeGaps()).isEqualTo("gap");
    }
}
