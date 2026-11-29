package com.dati.semantic.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.base.pojo.BaseResourcePO;
import com.dati.common.JsonUtils;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.model.Metric;
import com.dati.semantic.domain.model.Term;
import com.dati.base.RequestContext;
import com.dati.semantic.repository.dao.AssistantMessageDAO;
import com.dati.semantic.repository.dao.AssistantSessionDAO;
import com.dati.semantic.repository.dao.MetricDAO;
import com.dati.semantic.repository.dao.SubjectDAO;
import com.dati.semantic.repository.dao.TermDAO;
import com.dati.semantic.repository.po.AssistantMessagePO;
import com.dati.semantic.repository.po.AssistantSessionPO;
import com.dati.semantic.repository.po.MetricPO;
import com.dati.semantic.repository.po.SubjectPO;
import com.dati.semantic.repository.po.TermPO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * Conversational semantic assistant. The model can read the catalog and draft
 * changes, but nothing is written during a chat round: proposals are returned to
 * the UI and only applied when the user confirms them through the apply endpoint,
 * which re-checks permissions through the domain services.
 */
@Slf4j
@Service
public class AssistantChatService {

    private static final java.util.Set<String> INFLIGHT = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static final int MAX_HISTORY = 20;
    private static final int MAX_TITLE = 60;
    private static final int CATALOG_PAGE_SIZE = 100;
    private static final int MAX_CATALOG_RESULTS = 20;
    private static final Pattern CATALOG_TOKEN = Pattern.compile("[\\p{L}\\p{N}]+");

    /** A change the user still has to confirm. */
    public record Proposal(String kind, String targetId, String targetName, String field,
                           String currentValue, String proposedValue, String reason) {
    }

    public record ChatOutcome(String sessionId, String reply, List<Proposal> proposals, boolean llmConfigured) {
    }

    private static final List<String> METRIC_FIELDS = List.of(
        "description", "aliases", "grain", "time_field", "numerator_expression", "denominator_expression");
    private static final List<String> TERM_FIELDS = List.of("description", "aliases");

    private final AssistantChatLlmClient llmClient;
    private final SubjectDAO subjectDAO;
    private final MetricDAO metricDAO;
    private final TermDAO termDAO;
    private final MetricService metricService;
    private final TermService termService;
    private final PermissionService permissionService;
    private final AssistantConfigService configService;
    private final AssistantSessionDAO sessionDAO;
    private final AssistantMessageDAO messageDAO;

    public AssistantChatService(AssistantChatLlmClient llmClient, SubjectDAO subjectDAO,
                                MetricDAO metricDAO, TermDAO termDAO,
                                MetricService metricService, TermService termService,
                                PermissionService permissionService,
                                AssistantConfigService configService,
                                AssistantSessionDAO sessionDAO, AssistantMessageDAO messageDAO) {
        this.llmClient = llmClient;
        this.subjectDAO = subjectDAO;
        this.metricDAO = metricDAO;
        this.termDAO = termDAO;
        this.metricService = metricService;
        this.termService = termService;
        this.permissionService = permissionService;
        this.configService = configService;
        this.sessionDAO = sessionDAO;
        this.messageDAO = messageDAO;
    }

    /**
     * Runs one conversation turn: the user message is appended to the session,
     * the model may call read-only catalog tools and draft proposals, and the
     * final reply is persisted. Sessions are owned by their creator.
     */
    public ChatOutcome chat(String sessionId, String message) {
        if (!llmClient.configured()) {
            return new ChatOutcome(sessionId, null, List.of(), false);
        }
        if (message == null || message.isBlank()) {
            throw new DatiException(ErrorCode.SM_ASSISTANT_INVALID_DRAFT, "message must not be blank");
        }
        AssistantSessionPO session = resolveSession(sessionId, message);
        if (!INFLIGHT.add(session.getId())) {
            throw new DatiException(ErrorCode.SM_ASSISTANT_INVALID_DRAFT,
                "a turn is already in progress for this conversation");
        }
        try {
            return runTurn(session, message, null, null);
        } finally {
            INFLIGHT.remove(session.getId());
        }
    }

    /**
     * Streaming variant of chat: status and content events are forwarded to the
     * listener as the turn progresses. The listener runs on the caller thread.
     */
    public void chatStream(String sessionId, String message, StreamListener listener) {
        if (!llmClient.configured()) {
            listener.onDone(new ChatOutcome(sessionId, null, List.of(), false));
            return;
        }
        if (message == null || message.isBlank()) {
            throw new DatiException(ErrorCode.SM_ASSISTANT_INVALID_DRAFT, "message must not be blank");
        }
        AssistantSessionPO session = resolveSession(sessionId, message);
        if (!INFLIGHT.add(session.getId())) {
            throw new DatiException(ErrorCode.SM_ASSISTANT_INVALID_DRAFT,
                "a turn is already in progress for this conversation");
        }
        try {
            ChatOutcome outcome = runTurn(session, message, listener::onDelta, listener::onStatus);
            listener.onDone(outcome);
        } catch (RuntimeException e) {
            listener.onError(e);
        } finally {
            INFLIGHT.remove(session.getId());
        }
    }

    /** Events of one streaming conversation turn. */
    public interface StreamListener {
        default void onStatus(String status) {
        }
        void onDelta(String token);
        void onDone(ChatOutcome outcome);
        void onError(RuntimeException error);
    }

    private ChatOutcome runTurn(AssistantSessionPO session, String message,
                                java.util.function.Consumer<String> deltaConsumer,
                                java.util.function.Consumer<String> statusConsumer) {
        List<AssistantMessagePO> stored = messageDAO.findBySessionIdOrderByCreatedAtAsc(session.getId());
        List<Map<String, Object>> messages = new ArrayList<>();
        messages.add(Map.of("role", "system", "content", systemPrompt()));
        int start = Math.max(0, stored.size() - MAX_HISTORY);
        for (AssistantMessagePO msg : stored.subList(start, stored.size())) {
            messages.add(Map.of("role", msg.getRole(), "content", msg.getContent() == null ? "" : msg.getContent()));
        }
        messages.add(Map.of("role", "user", "content", message));
        String userMessageId = persistMessage(session.getId(), "user", message, null);
        try {
        AssistantConfigService.BehaviorSettings behavior = configService.behavior();
        List<Proposal> proposals = new ArrayList<>();
        String reply = null;
        for (int round = 0; round < behavior.maxRounds(); round++) {
            AssistantChatLlmClient.ChatResult result = deltaConsumer == null
                ? llmClient.chat(messages, toolSchemas())
                : llmClient.chatStream(messages, toolSchemas(), deltaConsumer);
            messages.add(result.rawAssistantMessage());
            if (result.toolCalls().isEmpty()) {
                reply = result.content();
                break;
            }
            for (AssistantChatLlmClient.ToolCall call : result.toolCalls()) {
                if (statusConsumer != null) {
                    statusConsumer.accept(call.name());
                }
                String toolResult = executeTool(call, proposals);
                Map<String, Object> toolMessage = new LinkedHashMap<>();
                toolMessage.put("role", "tool");
                toolMessage.put("tool_call_id", call.id());
                toolMessage.put("content", toolResult);
                messages.add(toolMessage);
            }
        }
        if (reply == null) {
            reply = "Reached the maximum number of reasoning rounds; please narrow the request.";
        }
        persistMessage(session.getId(), "assistant", reply, proposals);
        return new ChatOutcome(session.getId(), reply, proposals, true);
        } catch (RuntimeException e) {
            // A failed turn must not leave an unanswered prompt behind: remove the
            // user message again, and the session too when this was its first turn.
            try {
                messageDAO.deleteById(userMessageId);
            } catch (RuntimeException cleanupError) {
                log.warn("failed to clean up unsuccessful turn: {}", cleanupError.getMessage());
            }
            throw e;
        }
    }

    private AssistantSessionPO resolveSession(String sessionId, String firstMessage) {
        String userName = RequestContext.getUser().getName();
        if (sessionId != null && !sessionId.isBlank()) {
            AssistantSessionPO session = sessionDAO.findById(sessionId)
                .orElseThrow(() -> new DatiException(ErrorCode.SM_ASSISTANT_INVALID_DRAFT, "session not found"));
            if (!userName.equals(session.getCreatedBy())) {
                throw new DatiException(ErrorCode.PERMISSION_DENIED);
            }
            return session;
        }
        AssistantSessionPO session = new AssistantSessionPO();
        String title = firstMessage.length() > MAX_TITLE ? firstMessage.substring(0, MAX_TITLE) : firstMessage;
        session.setTitle(title);
        session.setCreatedBy(userName);
        return sessionDAO.save(session);
    }

    private String persistMessage(String sessionId, String role, String content, List<Proposal> proposals) {
        sessionDAO.findById(sessionId).ifPresent(session -> {
            // Dirtying the row lets @UpdateTimestamp float a resumed chat to the top.
            session.setUpdatedAt(Instant.now());
            sessionDAO.save(session);
        });
        AssistantMessagePO po = new AssistantMessagePO();
        po.setSessionId(sessionId);
        po.setRole(role);
        po.setContent(content);
        if (proposals != null && !proposals.isEmpty()) {
            po.setProposals(proposals.stream().map(p -> {
                Map<String, Object> map = new LinkedHashMap<String, Object>();
                map.put("kind", p.kind());
                map.put("target_id", p.targetId());
                map.put("target_name", p.targetName());
                map.put("field", p.field());
                map.put("current_value", p.currentValue());
                map.put("proposed_value", p.proposedValue());
                map.put("reason", p.reason());
                return map;
            }).toList());
        }
        return messageDAO.save(po).getId();
    }

    /** Lists the current user's non-empty sessions, most recent first. Sessions
     *  whose only turn failed before any reply hold no messages and are hidden. */
    public List<AssistantSessionPO> listSessions() {
        return sessionDAO.findNonEmptyByCreatedByOrderByUpdatedAtDesc(RequestContext.getUser().getName());
    }

    /** Loads the messages of a session owned by the current user. */
    public List<AssistantMessagePO> sessionMessages(String sessionId) {
        AssistantSessionPO session = sessionDAO.findById(sessionId)
            .orElseThrow(() -> new DatiException(ErrorCode.SM_ASSISTANT_INVALID_DRAFT, "session not found"));
        if (!RequestContext.getUser().getName().equals(session.getCreatedBy())) {
            throw new DatiException(ErrorCode.PERMISSION_DENIED);
        }
        return messageDAO.findBySessionIdOrderByCreatedAtAsc(sessionId);
    }

    /** Deletes a session and its messages; only the owner may delete. */
    @org.springframework.transaction.annotation.Transactional
    public void deleteSession(String sessionId) {
        AssistantSessionPO session = sessionDAO.findById(sessionId)
            .orElseThrow(() -> new DatiException(ErrorCode.SM_ASSISTANT_INVALID_DRAFT, "session not found"));
        if (!RequestContext.getUser().getName().equals(session.getCreatedBy())) {
            throw new DatiException(ErrorCode.PERMISSION_DENIED);
        }
        messageDAO.deleteBySessionId(sessionId);
        sessionDAO.delete(session);
    }

    private String executeTool(AssistantChatLlmClient.ToolCall call, List<Proposal> proposals) {
        try {
            JsonNode args = JsonUtils.parseJson(call.argumentsJson());
            return switch (call.name()) {
                case "list_subjects" -> listSubjects();
                case "search_metrics" -> searchMetrics(args.path("keyword").asText(""),
                    args.path("subject_id").asText(null));
                case "search_terms" -> searchTerms(args.path("keyword").asText(""),
                    args.path("subject_id").asText(null));
                case "get_metric_detail" -> metricDetail(args.path("id").asText(""));
                case "get_term_detail" -> termDetail(args.path("id").asText(""));
                case "propose_change" -> proposeChange(args, proposals);
                default -> "{\"error\": \"unknown tool\"}";
            };
        } catch (DatiException e) {
            return "{\"error\": \"" + e.getMessage().replace("\"", "'") + "\"}";
        } catch (RuntimeException e) {
            log.warn("Assistant tool {} failed: {}", call.name(), e.getMessage());
            return "{\"error\": \"tool execution failed\"}";
        }
    }

    private List<SubjectPO> accessibleSubjects() {
        List<SubjectPO> result = new ArrayList<>();
        for (SubjectPO po : subjectDAO.findAll()) {
            if (permissionService.canSubject(po.getId(), Permission.VIEW)) {
                result.add(po);
            }
        }
        return result;
    }

    private String listSubjects() {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (SubjectPO po : accessibleSubjects()) {
            rows.add(Map.of("id", po.getId(), "name", po.getName(),
                "description", po.getDescription() == null ? "" : po.getDescription()));
        }
        return JsonUtils.toJson(Map.of("subjects", rows));
    }

    private boolean canAccess(String subjectId) {
        return subjectId != null && permissionService.canSubject(subjectId, Permission.VIEW);
    }

    private String searchMetrics(String keyword, String subjectId) {
        var subjects = catalogSubjects(subjectId);
        var ids = List.copyOf(subjects.keySet());
        return searchCatalog("metrics", keyword, ids, (token, page) -> metricDAO.searchAssistantCatalog(ids, token, page),
            MetricPO::getAliases, po -> Map.of("id", po.getId(), "code", nullSafe(po.getCode()),
                "name", nullSafe(po.getName()), "subject_id", po.getSubjectId(), "subject_name",
                nullSafe(subjects.get(po.getSubjectId()).getName())));
    }

    private String searchTerms(String keyword, String subjectId) {
        var subjects = catalogSubjects(subjectId);
        var ids = List.copyOf(subjects.keySet());
        return searchCatalog("terms", keyword, ids, (token, page) -> termDAO.searchAssistantCatalog(ids, token, page),
            TermPO::getAliases, po -> Map.of("id", po.getId(), "name", nullSafe(po.getName()),
                "subject_id", po.getSubjectId(), "subject_name", nullSafe(subjects.get(po.getSubjectId()).getName())));
    }

    private Map<String, SubjectPO> catalogSubjects(String subjectId) {
        if (subjectId != null && !subjectId.isBlank()) {
            return subjectDAO.findById(subjectId).filter(subject -> canAccess(subject.getId()))
                .map(subject -> Map.of(subject.getId(), subject)).orElseGet(Map::of);
        }
        Map<String, SubjectPO> subjects = new LinkedHashMap<>();
        accessibleSubjects().forEach(subject -> subjects.put(subject.getId(), subject));
        return subjects;
    }

    private <T extends BaseResourcePO> String searchCatalog(
            String kind, String keyword, List<String> subjectIds, BiFunction<String, Pageable, List<T>> query,
            Function<T, List<String>> aliases, Function<T, Map<String, Object>> row) {
        if (subjectIds.isEmpty()) {
            return JsonUtils.toJson(Map.of(kind, List.of()));
        }
        String kw = nullSafe(keyword).toLowerCase(Locale.ROOT);
        var tokenMatch = CATALOG_TOKEN.matcher(kw);
        String token = tokenMatch.find() ? tokenMatch.group() : "";
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int page = 0; ; page++) {
            var candidates = query.apply(token, PageRequest.of(page, CATALOG_PAGE_SIZE));
            for (T po : candidates) {
                var names = aliases.apply(po);
                String haystack = (nullSafe(po.getName()) + " " + nullSafe(po.getDescription()) + " "
                    + String.join(" ", names == null ? List.of() : names)).toLowerCase(Locale.ROOT);
                if (!kw.isBlank() && !haystack.contains(kw)) {
                    continue;
                }
                rows.add(row.apply(po));
                if (rows.size() >= MAX_CATALOG_RESULTS) {
                    return JsonUtils.toJson(Map.of(kind, rows, "truncated", true));
                }
            }
            if (candidates.size() < CATALOG_PAGE_SIZE) {
                return JsonUtils.toJson(Map.of(kind, rows));
            }
        }
    }

    private String metricDetail(String id) {
        MetricPO po = metricDAO.findById(id)
            .orElseThrow(() -> new DatiException(ErrorCode.SM_METRIC_NOT_FOUND, id));
        if (!canAccess(po.getSubjectId())) {
            throw new DatiException(ErrorCode.PERMISSION_DENIED);
        }
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("id", po.getId());
        detail.put("code", nullSafe(po.getCode()));
        detail.put("name", nullSafe(po.getName()));
        detail.put("description", nullSafe(po.getDescription()));
        detail.put("aliases", po.getAliases() == null ? List.of() : po.getAliases());
        detail.put("grain", nullSafe(po.getGrain()));
        detail.put("time_field", nullSafe(po.getTimeField()));
        detail.put("numerator_expression", nullSafe(po.getNumeratorExpression()));
        detail.put("denominator_expression", nullSafe(po.getDenominatorExpression()));
        detail.put("measure_expression", nullSafe(po.getMeasureExpression()));
        detail.put("fact_table", nullSafe(po.getFactTableName()));
        detail.put("permission_dimension", nullSafe(po.getPermissionDimension()));
        return JsonUtils.toJson(detail);
    }

    private String termDetail(String id) {
        TermPO po = termDAO.findById(id)
            .orElseThrow(() -> new DatiException(ErrorCode.SM_TERM_NOT_FOUND, id));
        if (!canAccess(po.getSubjectId())) {
            throw new DatiException(ErrorCode.PERMISSION_DENIED);
        }
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("id", po.getId());
        detail.put("name", nullSafe(po.getName()));
        detail.put("description", nullSafe(po.getDescription()));
        detail.put("aliases", po.getAliases() == null ? List.of() : po.getAliases());
        return JsonUtils.toJson(detail);
    }

    private String proposeChange(JsonNode args, List<Proposal> proposals) {
        String kind = args.path("kind").asText("");
        String targetId = args.path("target_id").asText("");
        String field = args.path("field").asText("");
        String value = args.path("proposed_value").asText("");
        String reason = args.path("reason").asText("");
        if (value.isBlank()) {
            return "{\"error\": \"proposed_value must not be blank\"}";
        }

        String current;
        String targetName;
        String subjectId;
        if ("metric".equals(kind)) {
            if (!METRIC_FIELDS.contains(field)) {
                return "{\"error\": \"unsupported metric field\"}";
            }
            MetricPO po = metricDAO.findById(targetId)
                .orElseThrow(() -> new DatiException(ErrorCode.SM_METRIC_NOT_FOUND, targetId));
            subjectId = po.getSubjectId();
            targetName = po.getName();
            current = metricField(po, field);
        } else if ("term".equals(kind)) {
            if (!TERM_FIELDS.contains(field)) {
                return "{\"error\": \"unsupported term field\"}";
            }
            TermPO po = termDAO.findById(targetId)
                .orElseThrow(() -> new DatiException(ErrorCode.SM_TERM_NOT_FOUND, targetId));
            subjectId = po.getSubjectId();
            targetName = po.getName();
            current = termField(po, field);
        } else {
            return "{\"error\": \"kind must be metric or term\"}";
        }
        if (!permissionService.canSubject(subjectId, Permission.EDIT)) {
            return "{\"error\": \"no edit permission on the owning subject\"}";
        }
        proposals.add(new Proposal(kind, targetId, targetName, field, current, value, reason));
        return "{\"status\": \"proposal_created\", \"note\": \"the change is a draft until the user confirms it in the UI\"}";
    }

    private String metricField(MetricPO po, String field) {
        return switch (field) {
            case "description" -> nullSafe(po.getDescription());
            case "aliases" -> po.getAliases() == null ? "" : String.join(",", po.getAliases());
            case "grain" -> nullSafe(po.getGrain());
            case "time_field" -> nullSafe(po.getTimeField());
            case "numerator_expression" -> nullSafe(po.getNumeratorExpression());
            case "denominator_expression" -> nullSafe(po.getDenominatorExpression());
            default -> "";
        };
    }

    private String termField(TermPO po, String field) {
        return "description".equals(field) ? nullSafe(po.getDescription())
            : po.getAliases() == null ? "" : String.join(",", po.getAliases());
    }

    /**
     * Applies one user-confirmed proposal through the domain services, which
     * re-enforce edit permission. Re-applying the same value reports already_applied.
     */
    public String applyProposal(Proposal proposal) {
        if ("metric".equals(proposal.kind())) {
            MetricPO po = metricDAO.findById(proposal.targetId())
                .orElseThrow(() -> new DatiException(ErrorCode.SM_METRIC_NOT_FOUND, proposal.targetId()));
            if (metricField(po, proposal.field()).equals(proposal.proposedValue())) {
                return "already_applied";
            }
            if (!metricField(po, proposal.field()).equals(proposal.currentValue())) {
                return "conflict";
            }
            Metric patch = new Metric();
            // Patch semantics: null means keep the stored value. The model initializes
            // collections and limits with defaults, so anything not explicitly patched
            // must be nulled out or the update would wipe stored values.
            patch.setAliases(null);
            patch.setAllowedDimensions(null);
            patch.setDimensionMappings(null);
            patch.setParameters(null);
            patch.setTimeout(null);
            patch.setMaxRows(null);            switch (proposal.field()) {
                case "description" -> patch.setDescription(proposal.proposedValue());
                case "aliases" -> patch.setAliases(splitAliases(proposal.proposedValue()));
                case "grain" -> patch.setGrain(proposal.proposedValue());
                case "time_field" -> patch.setTimeField(proposal.proposedValue());
                case "numerator_expression" -> patch.setNumeratorExpression(proposal.proposedValue());
                case "denominator_expression" -> patch.setDenominatorExpression(proposal.proposedValue());
                default -> throw new DatiException(ErrorCode.SM_ASSISTANT_INVALID_DRAFT,
                    "unsupported metric field " + proposal.field());
            }
            metricService.updateMetric(proposal.targetId(), patch);
            return "applied";
        }
        if ("term".equals(proposal.kind())) {
            TermPO po = termDAO.findById(proposal.targetId())
                .orElseThrow(() -> new DatiException(ErrorCode.SM_TERM_NOT_FOUND, proposal.targetId()));
            if (termField(po, proposal.field()).equals(proposal.proposedValue())) {
                return "already_applied";
            }
            if (!termField(po, proposal.field()).equals(proposal.currentValue())) {
                return "conflict";
            }
            Term patch = new Term();
            patch.setAliases(null);
            patch.setRelations(null);
            if ("description".equals(proposal.field())) {
                patch.setDescription(proposal.proposedValue());
            } else if ("aliases".equals(proposal.field())) {
                patch.setAliases(splitAliases(proposal.proposedValue()));
            } else {
                throw new DatiException(ErrorCode.SM_ASSISTANT_INVALID_DRAFT,
                    "unsupported term field " + proposal.field());
            }
            termService.updateTerm(proposal.targetId(), patch);
            return "applied";
        }
        throw new DatiException(ErrorCode.SM_ASSISTANT_INVALID_DRAFT, "unsupported kind " + proposal.kind());
    }

    private List<String> splitAliases(String value) {
        List<String> result = new ArrayList<>();
        for (String part : value.split(",")) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty() && !result.contains(trimmed)) {
                result.add(trimmed);
            }
        }
        return result;
    }

    private String nullSafe(String value) {
        return value == null ? "" : value;
    }

    private String systemPrompt() {
        String override = configService.behavior().systemPrompt();
        String base = """
            You are a semantic modeling assistant inside XIAOAI, an enterprise data governance
            platform. You help users understand, configure, and revise business semantics
            (metrics and business terms). Reply in the user's language.

            Rules:
            - Use the tools to look up real catalog data before answering; never invent IDs or definitions.
            - When explaining a metric, cover its numerator/denominator or measure expression, grain,
              time field, and permission dimension in plain business language.
            - Any modification must go through propose_change exactly once per field. Never claim a
              change is saved: proposals only take effect after the user confirms them in the UI.
              After creating a proposal, summarize what will change and ask the user to confirm.
            - propose_change fields for metrics: description, aliases (comma-separated), grain,
              time_field, numerator_expression, denominator_expression. For terms: description, aliases.
            - If the user's request is ambiguous, ask one focused clarifying question.
            """;
        if (override != null && !override.isBlank()) {
            return base + "\nAdditional operator instructions:\n" + override;
        }
        return base;
    }

    private List<Map<String, Object>> toolSchemas() {
        List<Map<String, Object>> tools = new ArrayList<>();
        tools.add(tool("list_subjects", "List subjects the current user can view",
            Map.of("type", "object", "properties", Map.of())));
        tools.add(tool("search_metrics", "Search metrics by keyword in name, aliases, or description",
            Map.of("type", "object", "properties", Map.of(
                "keyword", Map.of("type", "string"),
                "subject_id", Map.of("type", "string", "description", "optional subject filter")))));
        tools.add(tool("search_terms", "Search business terms by keyword",
            Map.of("type", "object", "properties", Map.of(
                "keyword", Map.of("type", "string"),
                "subject_id", Map.of("type", "string", "description", "optional subject filter")))));
        tools.add(tool("get_metric_detail", "Get the full definition of a metric by id",
            Map.of("type", "object", "properties", Map.of("id", Map.of("type", "string")),
                "required", List.of("id"))));
        tools.add(tool("get_term_detail", "Get the full definition of a business term by id",
            Map.of("type", "object", "properties", Map.of("id", Map.of("type", "string")),
                "required", List.of("id"))));
        tools.add(tool("propose_change", "Draft a change to a metric or term field. Creates a proposal "
                + "the user must confirm; never writes directly.",
            Map.of("type", "object", "properties", Map.of(
                "kind", Map.of("type", "string", "enum", List.of("metric", "term")),
                "target_id", Map.of("type", "string"),
                "field", Map.of("type", "string"),
                "proposed_value", Map.of("type", "string"),
                "reason", Map.of("type", "string", "description", "why this change, shown to the user")),
                "required", List.of("kind", "target_id", "field", "proposed_value", "reason"))));
        return tools;
    }

    private Map<String, Object> tool(String name, String description, Map<String, Object> schema) {
        Map<String, Object> function = new LinkedHashMap<>();
        function.put("name", name);
        function.put("description", description);
        function.put("parameters", schema);
        return Map.of("type", "function", "function", function);
    }
}
