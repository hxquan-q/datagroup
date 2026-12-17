package com.dati.mcp.domain.service;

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

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

@DataJpaTest
@ActiveProfiles("test")
@DisplayName("McpQaLogService query specification tests")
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
        service = new McpQaLogService(qaLogDAO, permissionService, 90);
    }

    private McpQaLogPO saveAt(String serviceId, String clientApp, String question, String answer,
                              String outcome, String gaps, Instant createdAt) {
        McpQaLogPO saved = service.record(serviceId, 1, "10.0.0.1", clientApp, "Agent/1.0",
            new ReportQuerySessionArgs(question, answer, clientApp, outcome, gaps));
        entityManager.createQuery("update McpQaLogPO l set l.createdAt = :ts where l.id = :id")
            .setParameter("ts", createdAt)
            .setParameter("id", saved.getId())
            .executeUpdate();
        entityManager.clear();
        return saved;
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

        Page<McpQaLogPO> result = service.list(SERVICE_A, "50%_", null, null, null, null, null, NEWEST_FIRST);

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

        Page<McpQaLogPO> onlyGaps = service.list(SERVICE_A, null, null, null, true, null, null, NEWEST_FIRST);
        assertThat(onlyGaps.getContent()).extracting(McpQaLogPO::getQuestion).containsExactly("Q1");

        Page<McpQaLogPO> gapsDisabled = service.list(SERVICE_A, null, null, null, false, null, null, NEWEST_FIRST);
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

        Page<McpQaLogPO> fromOnly = service.list(SERVICE_A, null, "WorkBuddy", "partial", null,
            Instant.parse("2026-12-10T00:00:00Z"), null, NEWEST_FIRST);
        assertThat(fromOnly.getContent()).extracting(McpQaLogPO::getQuestion)
            .containsExactly("late", "in-range");

        Page<McpQaLogPO> bounded = service.list(SERVICE_A, null, "WorkBuddy", "partial", null,
            Instant.parse("2026-12-10T00:00:00Z"), Instant.parse("2026-12-15T00:00:00Z"), NEWEST_FIRST);
        assertThat(bounded.getContent()).extracting(McpQaLogPO::getQuestion)
            .containsExactly("in-range");
    }
}
