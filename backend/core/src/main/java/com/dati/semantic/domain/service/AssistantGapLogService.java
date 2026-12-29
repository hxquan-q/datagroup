package com.dati.semantic.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.JsonUtils;
import com.dati.mcp.domain.model.McpQaSourceType;
import com.dati.mcp.domain.model.McpQaTriageStatus;
import com.dati.mcp.domain.service.McpQaLogService;
import com.dati.mcp.repository.dao.McpQaLogDAO;
import com.dati.mcp.repository.po.McpQaLogPO;
import com.dati.semantic.domain.model.AssistantArtifacts;
import com.dati.semantic.domain.model.AssistantArtifacts.MetricEvidence;
import com.dati.semantic.domain.model.AssistantArtifacts.Persisted;
import com.dati.semantic.domain.model.AssistantArtifacts.QueryResult;
import com.dati.semantic.repository.po.AssistantMessagePO;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityNotFoundException;
import jakarta.persistence.LockModeType;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Records Experience Chat active feedback as CHAT_FEEDBACK entries in the MCP QA log triage pool.
 * Callers run inside a transaction after locking the reporter's conversation and checking reply ownership,
 * feedback state and current service permission.
 */
@Service
public class AssistantGapLogService {

    private static final Set<String> CATEGORIES = Set.of(
            "WRONG_ANSWER", "MISSING_KNOWLEDGE", "QUERY_FAILED", "OTHER");
    private static final String OUTCOME_ANSWERED = "answered";
    private static final String OUTCOME_FAILED = "failed";
    private static final int DEFAULT_RETENTION_DAYS = 90;

    private final McpQaLogDAO qaLogDAO;
    private final EntityManager persistence;
    private final int retentionDays;

    public AssistantGapLogService(McpQaLogDAO qaLogDAO, EntityManager persistence) {
        this(qaLogDAO, persistence, DEFAULT_RETENTION_DAYS);
    }

    @Autowired
    public AssistantGapLogService(McpQaLogDAO qaLogDAO, EntityManager persistence,
                                  @Value("${dati.mcp.qa-log.retention-days:90}") int retentionDays) {
        this.qaLogDAO = qaLogDAO;
        this.persistence = persistence;
        this.retentionDays = retentionDays > 0 ? retentionDays : DEFAULT_RETENTION_DAYS;
    }

    /**
     * Adds or updates the QA log for a reported turn. New rows start OPEN. Existing rows are editable only while
     * OPEN or WITHDRAWN (which reopens on an active report); IGNORED and RESOLVED rows stay untouched. Rows past
     * the configured retention window keep only non-sensitive metadata updates and never restore redacted body text.
     */
    @Transactional
    public void report(AssistantMessagePO prompt, AssistantMessagePO answer, String category, String description) {
        String serviceId = prompt == null ? null : serviceId(prompt.getContext());
        if (serviceId == null) {
            return;
        }
        String normalizedCategory = category(category);
        String sourceMessageId = answer != null ? answer.getId() : prompt.getId();
        if (sourceMessageId == null || sourceMessageId.isBlank()) {
            return;
        }
        String question = prompt.getContent() == null ? "" : prompt.getContent();
        String note = blankToNull(description);
        Persisted artifacts = answer == null ? null : answer.getArtifacts();
        Integer snapshotVersion = snapshotVersion(artifacts);
        String summary = summary(normalizedCategory, artifacts);
        String outcome = answer == null ? OUTCOME_FAILED : OUTCOME_ANSWERED;

        McpQaLogPO existing = qaLogDAO.findBySourceMessageId(sourceMessageId).orElse(null);
        if (existing != null) {
            McpQaLogPO row = lockRow(existing.getId());
            if (row == null) {
                return;
            }
            if (row.getTriageStatus() != McpQaTriageStatus.OPEN
                    && row.getTriageStatus() != McpQaTriageStatus.WITHDRAWN) {
                return;
            }
            if (expired(row)) {
                fillMetadata(row, serviceId, snapshotVersion, outcome, normalizedCategory, sourceMessageId);
                redactBody(row);
            } else {
                fill(row, serviceId, snapshotVersion, question, outcome, summary, note, normalizedCategory,
                        sourceMessageId);
            }
            row.setTriageStatus(McpQaTriageStatus.OPEN);
            qaLogDAO.save(row);
            return;
        }

        McpQaLogPO row = new McpQaLogPO();
        fill(row, serviceId, snapshotVersion, question, outcome, summary, note, normalizedCategory,
                sourceMessageId);
        row.setTriageStatus(McpQaTriageStatus.OPEN);
        qaLogDAO.save(row);
    }

    /**
     * Marks the OPEN QA log of a withdrawn or upvoted reply as WITHDRAWN. Missing or non-OPEN rows are left as is.
     */
    @Transactional
    public void withdraw(String replyId) {
        if (replyId == null || replyId.isBlank()) {
            return;
        }
        McpQaLogPO existing = qaLogDAO.findBySourceMessageId(replyId).orElse(null);
        if (existing == null) {
            return;
        }
        McpQaLogPO row = lockRow(existing.getId());
        if (row == null || row.getTriageStatus() != McpQaTriageStatus.OPEN) {
            return;
        }
        row.setTriageStatus(McpQaTriageStatus.WITHDRAWN);
        qaLogDAO.save(row);
    }

    private McpQaLogPO lockRow(String id) {
        McpQaLogPO row = qaLogDAO.lockById(id).orElse(null);
        if (row == null) {
            return null;
        }
        if (persistence != null && persistence.contains(row)) {
            try {
                persistence.refresh(row, LockModeType.PESSIMISTIC_WRITE);
            } catch (EntityNotFoundException e) {
                return null;
            }
        }
        return row;
    }

    private static void fill(McpQaLogPO row, String serviceId, Integer snapshotVersion, String question,
                             String outcome, String summary, String knowledgeGaps, String category,
                             String sourceMessageId) {
        fillMetadata(row, serviceId, snapshotVersion, outcome, category, sourceMessageId);
        row.setQuestion(question);
        row.setAnswerSummary(summary);
        row.setKnowledgeGaps(knowledgeGaps);
    }

    private static void fillMetadata(McpQaLogPO row, String serviceId, Integer snapshotVersion, String outcome,
                                     String category, String sourceMessageId) {
        row.setServiceId(serviceId);
        row.setSnapshotVersion(snapshotVersion);
        row.setOutcome(outcome);
        row.setSourceType(McpQaSourceType.CHAT_FEEDBACK);
        row.setSourceCategory(category);
        row.setSourceMessageId(sourceMessageId);
    }

    private boolean expired(McpQaLogPO row) {
        return row.getCreatedAt() != null
                && row.getCreatedAt().isBefore(Instant.now().minus(retentionDays, ChronoUnit.DAYS));
    }

    private static void redactBody(McpQaLogPO row) {
        row.setQuestion(McpQaLogService.REDACTED_PLACEHOLDER);
        row.setAnswerSummary(McpQaLogService.REDACTED_PLACEHOLDER);
        row.setKnowledgeGaps(null);
        row.setClientIp(null);
        row.setPeerIp(null);
        row.setUserAgent(null);
    }

    private static String serviceId(String contextJson) {
        if (contextJson == null || contextJson.isBlank()) {
            return null;
        }
        try {
            JsonNode context = JsonUtils.parseJson(contextJson);
            JsonNode serviceId = context.get("mcp_service_id");
            if (serviceId == null || !serviceId.isTextual()) {
                return null;
            }
            return blankToNull(serviceId.asText());
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String category(String raw) {
        String normalized = raw == null ? "" : raw.strip().toUpperCase(Locale.ROOT);
        if (!CATEGORIES.contains(normalized)) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER,
                    "category must be one of WRONG_ANSWER, MISSING_KNOWLEDGE, QUERY_FAILED, OTHER");
        }
        return normalized;
    }

    private static Integer snapshotVersion(Persisted artifacts) {
        if (artifacts == null) {
            return null;
        }
        Integer version = null;
        for (QueryResult result : artifacts.results()) {
            Integer used = result == null ? null : result.evidence() != null ? result.evidence().serviceVersion()
                : result.sqlEvidence() != null ? result.sqlEvidence().serviceVersion() : null;
            if (used == null) {
                continue;
            }
            if (version == null) {
                version = used;
            } else if (!version.equals(used)) {
                return null;
            }
        }
        return version;
    }

    private static String summary(String category, Persisted artifacts) {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("category", category);
        List<Map<String, Object>> metrics = metricRefs(artifacts);
        if (!metrics.isEmpty()) {
            summary.put("metrics", metrics);
        }
        return JsonUtils.toJson(summary);
    }

    private static List<Map<String, Object>> metricRefs(Persisted artifacts) {
        if (artifacts == null) {
            return List.of();
        }
        Set<MetricRef> refs = new LinkedHashSet<>();
        for (QueryResult result : artifacts.results()) {
            MetricEvidence evidence = result == null ? null : result.evidence();
            if (evidence == null) {
                continue;
            }
            String name = blankToNull(evidence.name());
            String code = blankToNull(evidence.code());
            Integer revision = evidence.revision();
            if (name != null || code != null || revision != null) {
                refs.add(new MetricRef(name, code, revision));
            }
        }
        List<Map<String, Object>> items = new ArrayList<>();
        for (MetricRef ref : refs) {
            Map<String, Object> item = new LinkedHashMap<>();
            if (ref.name() != null) {
                item.put("name", ref.name());
            }
            if (ref.code() != null) {
                item.put("code", ref.code());
            }
            if (ref.revision() != null) {
                item.put("revision", ref.revision());
            }
            items.add(item);
        }
        return items;
    }

    private static String blankToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.strip();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private record MetricRef(String name, String code, Integer revision) {
    }
}
