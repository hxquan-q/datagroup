package com.dati.mcp.domain.service;

import com.dati.common.ColumnText;
import com.dati.mcp.domain.model.McpQaSourceType;
import com.dati.mcp.domain.model.McpQaTriageStatus;
import com.dati.mcp.domain.model.param.ReportQuerySessionArgs;
import com.dati.mcp.repository.dao.McpQaLogDAO;
import com.dati.mcp.repository.po.McpQaLogPO;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.service.PermissionService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;

/**
 * The question/answer log of a published MCP service, written by report_query_session or Experience Chat feedback
 * and read back for governance triage.
 */
@Slf4j
@Service
public class McpQaLogService {

    /** Outcome recorded when the caller states none. */
    public static final String OUTCOME_ANSWERED = "answered";
    /** Placeholder written to NOT NULL text fields when an expired OPEN row is redacted. */
    public static final String REDACTED_PLACEHOLDER = "[REDACTED_AFTER_RETENTION]";

    private static final int QUESTION_LIMIT = 4000;
    private static final int ANSWER_LIMIT = 16000;
    private static final int CLIENT_APP_LIMIT = 128;
    private static final int CLIENT_VERSION_LIMIT = 64;
    private static final int USER_AGENT_LIMIT = 512;
    private static final int GAPS_LIMIT = 8000;
    private static final char LIKE_ESCAPE = '!';

    private final McpQaLogDAO qaLogDAO;
    private final PermissionService permissionService;
    private final int retentionDays;

    public McpQaLogService(McpQaLogDAO qaLogDAO,
                           PermissionService permissionService,
                           @Value("${dati.mcp.qa-log.retention-days:90}") int retentionDays) {
        this.qaLogDAO = qaLogDAO;
        this.permissionService = permissionService;
        this.retentionDays = retentionDays > 0 ? retentionDays : 90;
    }

    /**
     * Writes one turn reported by report_query_session. Normal answered turns without semantic gaps start as
     * {@link McpQaTriageStatus#NONE}; turns with non-blank gaps or non-answered outcomes enter {@link McpQaTriageStatus#OPEN}.
     */
    public McpQaLogPO record(String serviceId, Integer snapshotVersion, String clientIp, String peerIp,
                             String clientApp, String clientVersion, String userAgent, ReportQuerySessionArgs args) {
        String outcome = blankToNull(args.outcome());
        String resolvedOutcome = outcome == null ? OUTCOME_ANSWERED : outcome;
        String gaps = blankToNull(ColumnText.fit(args.knowledgeGaps(), GAPS_LIMIT));
        McpQaLogPO po = new McpQaLogPO();
        po.setServiceId(serviceId);
        po.setSnapshotVersion(snapshotVersion);
        po.setClientIp(ColumnText.fit(clientIp, 45));
        po.setPeerIp(ColumnText.fit(peerIp, 45));
        po.setClientApp(ColumnText.fit(clientApp, CLIENT_APP_LIMIT));
        po.setClientVersion(ColumnText.fit(clientVersion, CLIENT_VERSION_LIMIT));
        po.setUserAgent(ColumnText.fit(userAgent, USER_AGENT_LIMIT));
        po.setQuestion(ColumnText.fit(args.question(), QUESTION_LIMIT));
        po.setAnswerSummary(ColumnText.fit(args.answerSummary(), ANSWER_LIMIT));
        po.setOutcome(resolvedOutcome);
        po.setKnowledgeGaps(gaps);
        po.setSourceType(McpQaSourceType.MCP_CLIENT);
        po.setTriageStatus(needsTriage(resolvedOutcome, gaps) ? McpQaTriageStatus.OPEN : McpQaTriageStatus.NONE);
        // saveAndFlush: the row's timestamps are database defaults, and the tool returns the stored row as its receipt.
        return qaLogDAO.saveAndFlush(po);
    }

    public static boolean needsTriage(String outcome, String knowledgeGaps) {
        boolean hasGaps = knowledgeGaps != null && !knowledgeGaps.isBlank();
        boolean nonAnswered = outcome != null && !OUTCOME_ANSWERED.equalsIgnoreCase(outcome);
        return hasGaps || nonAnswered;
    }

    /**
     * One page of the service's log, newest first. Users with VIEW-only access cannot see {@link McpQaSourceType#CHAT_FEEDBACK}
     * rows; only service editors can read internal chat feedback.
     */
    public Page<McpQaLogPO> list(String serviceId, String keyword, String clientApp, String outcome,
                                 Boolean hasGaps, McpQaTriageStatus triageStatus, Instant from, Instant to,
                                 Pageable pageable) {
        permissionService.requireMcpService(serviceId, Permission.VIEW);
        boolean includeChatFeedback = permissionService.canMcpService(serviceId, Permission.EDIT);
        return qaLogDAO.findAll(
                where(serviceId, keyword, clientApp, outcome, hasGaps, triageStatus, from, to, includeChatFeedback),
                pageable);
    }

    /** Reads specific logs belonging to one service, enforcing VIEW and hiding CHAT_FEEDBACK from non-editors. */
    public List<McpQaLogPO> listByIds(String serviceId, Collection<String> ids) {
        permissionService.requireMcpService(serviceId, Permission.VIEW);
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        boolean includeChatFeedback = permissionService.canMcpService(serviceId, Permission.EDIT);
        return qaLogDAO.findByServiceIdAndIdIn(serviceId, ids).stream()
                .filter(row -> includeChatFeedback || row.getSourceType() != McpQaSourceType.CHAT_FEEDBACK)
                .toList();
    }

    /**
     * Deletes expired terminal logs (NONE/RESOLVED/IGNORED/WITHDRAWN) and redacts personal free text on expired
     * OPEN logs without deleting the open backlog entry (runs daily at 03:15).
     */
    @Scheduled(cron = "0 15 3 * * ?")
    @Transactional
    public int cleanupExpiredData() {
        Instant cutoff = Instant.now().minus(retentionDays, ChronoUnit.DAYS);
        log.info("Cleaning up MCP QA logs older than {} (retention: {} days)", cutoff, retentionDays);
        try {
            int deleted = qaLogDAO.deleteExpiredExceptStatus(cutoff, McpQaTriageStatus.OPEN);
            List<McpQaLogPO> expiredOpen = qaLogDAO.findExpiredByStatus(cutoff, McpQaTriageStatus.OPEN);
            int redacted = 0;
            for (McpQaLogPO row : expiredOpen) {
                boolean changed = false;
                if (!REDACTED_PLACEHOLDER.equals(row.getQuestion())) {
                    row.setQuestion(REDACTED_PLACEHOLDER);
                    changed = true;
                }
                if (!REDACTED_PLACEHOLDER.equals(row.getAnswerSummary())) {
                    row.setAnswerSummary(REDACTED_PLACEHOLDER);
                    changed = true;
                }
                if (row.getClientIp() != null) {
                    row.setClientIp(null);
                    changed = true;
                }
                if (row.getPeerIp() != null) {
                    row.setPeerIp(null);
                    changed = true;
                }
                if (row.getUserAgent() != null) {
                    row.setUserAgent(null);
                    changed = true;
                }
                if (row.getKnowledgeGaps() != null) {
                    row.setKnowledgeGaps(null);
                    changed = true;
                }
                if (changed) {
                    qaLogDAO.save(row);
                    redacted++;
                }
            }
            if (redacted > 0) {
                qaLogDAO.flush();
            }
            return deleted;
        } catch (Exception e) {
            log.error("Failed to clean up expired MCP QA logs: {}", e.getMessage(), e);
            return 0;
        }
    }

    private static Specification<McpQaLogPO> where(String serviceId, String keyword, String clientApp,
                                                    String outcome, Boolean hasGaps, McpQaTriageStatus triageStatus,
                                                    Instant from, Instant to, boolean includeChatFeedback) {
        String pattern = like(keyword);
        List<Specification<McpQaLogPO>> conditions = new ArrayList<>();
        conditions.add((root, query, cb) -> cb.equal(root.get(McpQaLogPO.Fields.serviceId), serviceId));
        if (!includeChatFeedback) {
            conditions.add((root, query, cb) -> cb.notEqual(root.get(McpQaLogPO.Fields.sourceType), McpQaSourceType.CHAT_FEEDBACK));
        }
        if (pattern != null) {
            conditions.add((root, query, cb) -> cb.or(
                cb.like(cb.lower(root.get(McpQaLogPO.Fields.question)), pattern, LIKE_ESCAPE),
                cb.like(cb.lower(root.get(McpQaLogPO.Fields.answerSummary)), pattern, LIKE_ESCAPE),
                cb.like(cb.lower(root.get(McpQaLogPO.Fields.knowledgeGaps)), pattern, LIKE_ESCAPE)));
        }
        String app = blankToNull(clientApp);
        if (app != null) {
            conditions.add((root, query, cb) -> cb.equal(root.get(McpQaLogPO.Fields.clientApp), app));
        }
        String status = blankToNull(outcome);
        if (status != null) {
            conditions.add((root, query, cb) -> cb.equal(root.get(McpQaLogPO.Fields.outcome), status));
        }
        if (triageStatus != null) {
            conditions.add((root, query, cb) -> cb.equal(root.get(McpQaLogPO.Fields.triageStatus), triageStatus));
        }
        if (Boolean.TRUE.equals(hasGaps)) {
            conditions.add((root, query, cb) -> cb.and(
                cb.isNotNull(root.get(McpQaLogPO.Fields.knowledgeGaps)),
                cb.notEqual(cb.trim(root.get(McpQaLogPO.Fields.knowledgeGaps)), cb.literal(""))));
        }
        if (from != null) {
            conditions.add((root, query, cb) -> cb.greaterThanOrEqualTo(root.get(McpQaLogPO.Fields.createdAt), from));
        }
        if (to != null) {
            conditions.add((root, query, cb) -> cb.lessThanOrEqualTo(root.get(McpQaLogPO.Fields.createdAt), to));
        }
        return Specification.allOf(conditions);
    }

    /** Case-insensitive substring pattern with {@value #LIKE_ESCAPE} escaping literal wildcards; null when blank. */
    private static String like(String keyword) {
        String trimmed = blankToNull(keyword);
        if (trimmed == null) {
            return null;
        }
        String escaped = trimmed.toLowerCase(Locale.ROOT)
            .replace("!", "!!")
            .replace("%", "!%")
            .replace("_", "!_");
        return "%" + escaped + "%";
    }

    private static String blankToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.strip();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
