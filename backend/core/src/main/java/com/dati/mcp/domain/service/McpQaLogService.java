package com.dati.mcp.domain.service;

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

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The question/answer log of a published MCP service, written by its report_query_session tool and read back by
 * admins: which clients ask what, how many turns reach an answer, and which business terms, enum codes, metrics, or
 * join paths the service's semantic base was missing.
 */
@Slf4j
@Service
public class McpQaLogService {

    /** Outcome recorded when the caller states none. */
    public static final String OUTCOME_ANSWERED = "answered";

    private static final int QUESTION_LIMIT = 4000;
    private static final int ANSWER_LIMIT = 16000;
    private static final int CLIENT_APP_LIMIT = 128;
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
     * Writes one turn to the service's log, truncating any text longer than the column holds so a long answer is
     * recorded in part instead of failing the call. An {@code outcome} the caller leaves blank is recorded as
     * {@value #OUTCOME_ANSWERED}.
     */
    public McpQaLogPO record(String serviceId, Integer snapshotVersion, String clientIp, String clientApp,
                             String userAgent, ReportQuerySessionArgs args) {
        String outcome = blankToNull(args.outcome());
        McpQaLogPO po = new McpQaLogPO();
        po.setServiceId(serviceId);
        po.setSnapshotVersion(snapshotVersion);
        po.setClientIp(truncate(clientIp, 45));
        po.setClientApp(truncate(clientApp, CLIENT_APP_LIMIT));
        po.setUserAgent(truncate(userAgent, USER_AGENT_LIMIT));
        po.setQuestion(truncate(args.question(), QUESTION_LIMIT));
        po.setAnswerSummary(truncate(args.answerSummary(), ANSWER_LIMIT));
        po.setOutcome(outcome == null ? OUTCOME_ANSWERED : outcome);
        po.setKnowledgeGaps(blankToNull(truncate(args.knowledgeGaps(), GAPS_LIMIT)));
        // saveAndFlush: the row's timestamps are database defaults, and the tool returns the stored row as its receipt.
        return qaLogDAO.saveAndFlush(po);
    }

    /**
     * One page of the service's log, newest first. {@code keyword} matches any part of a question, an answer
     * summary, or the recorded gaps; {@code hasGaps} keeps only rows whose gaps are not blank.
     */
    public Page<McpQaLogPO> list(String serviceId, String keyword, String clientApp, String outcome,
                                 Boolean hasGaps, Instant from, Instant to, Pageable pageable) {
        permissionService.requireMcpService(serviceId, Permission.VIEW);
        return qaLogDAO.findAll(where(serviceId, keyword, clientApp, outcome, hasGaps, from, to), pageable);
    }

    /** Deletes turns older than the retention window (runs daily at 03:15). */
    @Scheduled(cron = "0 15 3 * * ?")
    public int cleanupExpiredData() {
        Instant cutoff = Instant.now().minus(retentionDays, ChronoUnit.DAYS);
        log.info("Cleaning up MCP QA logs older than {} (retention: {} days)", cutoff, retentionDays);
        try {
            return qaLogDAO.deleteByCreatedAtBefore(cutoff);
        } catch (Exception e) {
            log.error("Failed to clean up expired MCP QA logs: {}", e.getMessage(), e);
            return 0;
        }
    }

    private static Specification<McpQaLogPO> where(String serviceId, String keyword, String clientApp,
                                                    String outcome, Boolean hasGaps, Instant from, Instant to) {
        String pattern = like(keyword);
        List<Specification<McpQaLogPO>> conditions = new ArrayList<>();
        conditions.add((root, query, cb) -> cb.equal(root.get(McpQaLogPO.Fields.serviceId), serviceId));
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

    private static String truncate(String value, int max) {
        return value != null && value.length() > max ? value.substring(0, max) : value;
    }
}