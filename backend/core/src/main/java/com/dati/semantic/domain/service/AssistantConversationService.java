package com.dati.semantic.domain.service;

import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.JsonUtils;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.model.AssistantArtifacts;
import com.dati.semantic.domain.model.AssistantArtifacts.ReadScope;
import com.dati.semantic.domain.model.AssistantArtifacts.QueryKind;
import com.dati.semantic.domain.model.AssistantMode;
import com.dati.semantic.domain.model.AssistantPageContext;
import com.dati.semantic.domain.model.AssistantSecret;
import com.dati.semantic.domain.model.AssistantTrace;
import com.dati.semantic.domain.service.AssistantChatService.ChatReply;
import com.dati.semantic.domain.service.AssistantChatService.Proposal;
import com.dati.semantic.repository.dao.AssistantSessionDAO;
import com.dati.semantic.repository.dao.AssistantSessionDAO.ConversationRow;
import com.dati.semantic.repository.dao.AssistantProposalDAO;
import com.dati.semantic.repository.dao.AssistantMessageDAO;
import com.dati.semantic.repository.po.AssistantSessionPO;
import com.dati.semantic.repository.po.AssistantProposalPO;
import com.dati.semantic.repository.po.AssistantMessagePO;
import com.dati.semantic.repository.po.AssistantMessagePO.Feedback;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.ResourceBundle;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.stream.Collectors;

import static com.dati.semantic.domain.service.AssistantConversationService.Status.FAILED;
import static com.dati.semantic.domain.service.AssistantConversationService.Status.RUNNING;
import static com.dati.semantic.domain.service.AssistantConversationService.Status.SUCCEEDED;

@Service
public class AssistantConversationService {

    public enum Status { FAILED, RUNNING, SUCCEEDED }

    /** Most recent proposal outcomes a started turn carries to the model. */
    private static final int MAX_PROPOSAL_RECORDS = 30;
    /** What a proposal record says when its target changed between drafting and confirmation. */
    static final String STALE_TARGET = "the target changed after this proposal was drafted; read it again and draft a new proposal";

    public record QuestionMatch(String turnId, String excerpt) {}
    public record Conversation(String id, String title, String updatedAt, AssistantMode mode,
                               @JsonInclude(JsonInclude.Include.NON_NULL) QuestionMatch match) {}
    public record ChatScope(String subjectId, @Schema(nullable = true) String mcpServiceId) {}
    public record ConversationDetail(Conversation conversation, List<Turn> turns,
                                     @JsonInclude(JsonInclude.Include.NON_NULL) ChatScope scope) {}
    public record Turn(String id, String message, @Schema(nullable = true) String reply, Status status,
                       List<SavedProposal> proposals, AssistantArtifacts artifacts,
                       @Schema(nullable = true) String replyId, @Schema(nullable = true) Feedback feedback,
                       AssistantTrace trace, @JsonProperty("gap_reportable") boolean gapReportable) {
        public Turn(String id, String message, @Schema(nullable = true) String reply, Status status,
                    List<SavedProposal> proposals, AssistantArtifacts artifacts,
                    @Schema(nullable = true) String replyId, @Schema(nullable = true) Feedback feedback,
                    AssistantTrace trace) {
            this(id, message, reply, status, proposals, artifacts, replyId, feedback, trace, false);
        }
    }
    /**
     * A turn ready for the model. {@code history} starts with a system entry holding the conversation's
     * proposal outcomes as JSON when it has any, followed by user and assistant messages.
     */
    public record StartedTurn(String conversationId, String turnId, String attemptId, AssistantMode mode,
                              AssistantPageContext context, List<Map<String, String>> history, ReadScope historyScope) {
        public StartedTurn(String conversationId, String turnId, String attemptId, AssistantMode mode,
                           AssistantPageContext context, List<Map<String, String>> history) {
            this(conversationId, turnId, attemptId, mode, context, history, ReadScope.EMPTY);
        }
    }
    public record TurnResult(Turn turn, boolean llmConfigured) {}
    /**
     * A stored proposal. {@code resultId} is the object an applied proposal created; {@code secret} names the
     * credential the confirmation card asks for; {@code lastError} says why the latest confirmation of a pending
     * proposal failed.
     */
    public record SavedProposal(String id, AssistantProposalPO.Status status, Proposal change,
                                @JsonProperty("result_id") @Schema(nullable = true) String resultId,
                                @Schema(nullable = true) AssistantSecret secret,
                                @JsonProperty("last_error") @Schema(nullable = true) String lastError,
                                @JsonProperty("index_sync_warning") @Schema(nullable = true) String indexSyncWarning) {
        public SavedProposal(String id, AssistantProposalPO.Status status, Proposal change,
                             String resultId, AssistantSecret secret, String lastError) {
            this(id, status, change, resultId, secret, lastError, null);
        }

        public SavedProposal withIndexSyncWarning(String warning) {
            return new SavedProposal(id, status, change, resultId, secret, lastError, warning);
        }

        static SavedProposal of(AssistantProposalPO proposal, AssistantProposalRegistry registry) {
            var change = JsonUtils.fromJson(proposal.getDraft(), Proposal.class);
            return new SavedProposal(proposal.getId(), proposal.getStatus(), change, proposal.getResultId(),
                registry.secret(change.kind()), proposal.getLastError(), null);
        }
    }

    private record Messages(AssistantMessagePO prompt, AssistantMessagePO answer) {
        Status status() {
            if (prompt.getAttemptExpiresAt() != null && prompt.getAttemptExpiresAt().isAfter(Instant.now())) {
                return RUNNING;
            }
            return answer == null ? FAILED : SUCCEEDED;
        }
    }

    private final AssistantSessionDAO sessions;
    private final AssistantMessageDAO messages;
    private final AssistantProposalDAO proposals;
    private final PermissionService permissions;
    private final AssistantProposalRegistry registry;
    private final AssistantGapLogService gaps;
    private final AssistantGovernedQuery queries;

    public AssistantConversationService(AssistantSessionDAO sessions, AssistantMessageDAO messages,
                                        AssistantProposalDAO proposals, PermissionService permissions,
                                        AssistantProposalRegistry registry, AssistantGapLogService gaps,
                                        AssistantGovernedQuery queries) {
        this.sessions = sessions;
        this.messages = messages;
        this.proposals = proposals;
        this.permissions = permissions;
        this.registry = registry;
        this.gaps = gaps;
        this.queries = queries;
    }

    @Transactional
    public Conversation create(String userId, AssistantMode mode) {
        if (mode == AssistantMode.platform) {
            permissions.requireAdmin();
        }
        var session = new AssistantSessionPO();
        session.setCreatedBy(userId);
        session.setMode(mode);
        return view(sessions.save(session));
    }

    @Transactional(readOnly = true)
    public List<Conversation> list(String userId, AssistantMode mode, String keyword) {
        if (mode == AssistantMode.platform && !permissions.isAdmin(RequestContext.getUser())) {
            return List.of();
        }
        if (keyword == null || keyword.isBlank()) {
            return sessions.listOwned(userId, mode).stream().map(this::view).toList();
        }
        var matches = new LinkedHashMap<String, Conversation>();
        for (var row : sessions.searchOwned(userId, mode, keyword.strip())) {
            var session = row.getConversation();
            matches.computeIfAbsent(session.getId(), ignored -> view(session, row.getTurnId() == null ? null
                : new QuestionMatch(row.getTurnId(), row.getExcerpt())));
        }
        return List.copyOf(matches.values());
    }

    @Transactional(readOnly = true)
    public AssistantMode mode(String userId, String id) {
        return owned(userId, id).getMode();
    }

    @Transactional(readOnly = true)
    public ConversationDetail read(String userId, String id) {
        var rows = sessions.readOwned(id, userId, AssistantProposalPO.Status.SUPERSEDED);
        if (rows.isEmpty()) {
            throw notFound();
        }
        if (rows.getFirst().getConversation().getMode() == AssistantMode.platform) {
            permissions.requireAdmin();
        }
        var byTurn = rows.stream().map(ConversationRow::getProposal).filter(Objects::nonNull)
            .collect(Collectors.groupingBy(AssistantProposalPO::getTurnId,
                Collectors.mapping(this::view, Collectors.toList())));
        var stored = rows.stream().map(ConversationRow::getMessage).filter(Objects::nonNull).distinct().toList();
        var conversation = rows.getFirst().getConversation();
        var history = turns(stored);
        var scope = conversation.getMode() == AssistantMode.chat && !history.isEmpty()
            ? selectedScope(history.getLast().prompt()) : null;
        return new ConversationDetail(view(conversation), history.stream()
            .map(turn -> view(turn, byTurn.getOrDefault(turn.prompt().getId(), List.of()))).toList(), scope);
    }

    private static ChatScope selectedScope(AssistantMessagePO prompt) {
        var context = contextOf(prompt);
        return context == null || context.subjectId() == null ? null
            : new ChatScope(context.subjectId(), context.mcpServiceId());
    }

    @Transactional(readOnly = true)
    public AssistantGovernedQuery.SavedQuery queryReference(String userId, String id, String turnId, String queryId) {
        var session = owned(userId, id);
        var turn = turns(id).stream().filter(item -> item.prompt().getId().equals(turnId)).findFirst()
            .orElseThrow(this::notFound);
        var persisted = turn.answer() == null ? null : turn.answer().getArtifacts();
        if (persisted == null) {
            throw notFound();
        }
        var reference = persisted.queries().stream().filter(query -> query.id().equals(queryId))
            .findFirst().orElseThrow(this::notFound);
        var scope = session.getMode() == AssistantMode.chat ? selectedScope(turn.prompt()) : null;
        if (scope != null && !Objects.equals(scope.mcpServiceId(), reference.serviceId())) throw notFound();
        return new AssistantGovernedQuery.SavedQuery(reference, scope == null ? null : scope.subjectId());
    }

    @Transactional
    public Conversation rename(String userId, String id, String title) {
        if (title == null || title.isBlank() || title.length() > 200) {
            throw new DatiException(ErrorCode.SM_ASSISTANT_INVALID_DRAFT, "invalid conversation title");
        }
        var session = lock(userId, id);
        session.setTitle(title.strip());
        return view(session);
    }

    @Transactional
    public void delete(String userId, String id) {
        var session = lock(userId, id);
        var turns = turns(id);
        if (!turns.isEmpty() && turns.getLast().status() == RUNNING) throw conflict();
        proposals.deleteByConversationIdAndStatusNot(id, AssistantProposalPO.Status.APPLIED);
        messages.deleteBySessionId(id);
        sessions.delete(session);
    }

    @Transactional
    public void setFeedback(String userId, String replyId, Feedback feedback) {
        setFeedback(userId, replyId, feedback, false, null, null);
    }

    @Transactional
    public void setFeedback(String userId, String replyId, Feedback feedback, boolean reportGap,
                            String category, String description) {
        var sessionId = messages.findOwnedReplySession(replyId, userId).orElseThrow(this::notFound);
        lock(userId, sessionId);
        var reply = messages.lockReply(replyId, sessionId).orElseThrow(this::notFound);
        var turn = replyTurn(sessionId, replyId);
        var prompt = turn == null ? null : turn.prompt();
        String serviceId = feedback == Feedback.DOWN && reportGap && prompt != null
            ? contextServiceId(prompt) : null;
        if (serviceId != null && (!permissions.canMcpService(serviceId, Permission.VIEW)
                || !answerAccessible(turn, readScope(turn)))) {
            throw new DatiException(ErrorCode.PERMISSION_DENIED);
        }
        reply.setFeedback(feedback);
        if (serviceId != null) {
            gaps.report(prompt, reply, category, description);
        } else if (feedback != Feedback.DOWN) {
            gaps.withdraw(replyId);
        }
    }

    @Transactional
    public void reportFailedGap(String userId, String turnId, String category, String description) {
        var sessionId = messages.findOwnedPromptSession(turnId, userId).orElseThrow(this::notFound);
        lock(userId, sessionId);
        var prompt = messages.lockPrompt(turnId, sessionId).orElseThrow(this::notFound);
        var turn = turns(sessionId).stream()
            .filter(item -> turnId.equals(item.prompt().getId()))
            .findFirst().orElseThrow(this::notFound);
        if (turn.answer() != null || turn.status() != FAILED) {
            throw invalidDraft("only failed turns can report a gap");
        }
        String serviceId = contextServiceId(prompt);
        if (serviceId == null) {
            throw invalidDraft("only turns with a service context can report a gap");
        }
        if (!permissions.canMcpService(serviceId, Permission.VIEW)) {
            throw new DatiException(ErrorCode.PERMISSION_DENIED);
        }
        gaps.report(prompt, null, category, description);
    }

    @Transactional
    public StartedTurn start(String userId, String id, String message, boolean retry, String turnId,
                             AssistantPageContext context, Duration timeout) {
        var session = lock(userId, id);
        if (session.getMode() == AssistantMode.platform) {
            permissions.requireAdmin();
        }
        var stored = turns(id);
        if (!stored.isEmpty() && stored.getLast().status() == RUNNING) {
            throw conflict();
        }
        if (retry ? message != null : message == null || message.isBlank() || message.length() > 8_000) {
            throw new DatiException(ErrorCode.SM_ASSISTANT_INVALID_DRAFT,
                retry ? "retry cannot include a message" : "invalid assistant message");
        }

        AssistantMessagePO prompt;
        if (retry || turnId != null) {
            int index = stored.size() - 1;
            if (turnId != null) {
                while (index >= 0 && !turnId.equals(stored.get(index).prompt().getId())) {
                    index--;
                }
            }
            if (index < 0) {
                throw notFound();
            }
            var target = stored.get(index);
            prompt = target.prompt();
            context = contextOf(prompt);
            // An edit or retry replaces later turns in the original scope.
            if (session.getMode() == AssistantMode.chat && context != null) {
                if (context.mcpServiceId() != null) {
                    queries.active(context.mcpServiceId()).inSubject(context.subjectId());
                } else if (context.subjectId() != null) {
                    permissions.requireSubject(context.subjectId(), Permission.VIEW);
                }
            }
            if (!retry) {
                prompt.setContent(message.strip());
                discardReply(target);
            }
            if (index + 1 < stored.size()) {
                discardLaterTurns(stored.subList(index + 1, stored.size()));
            }
            stored.subList(index, stored.size()).clear();
        } else {
            prompt = newMessage(id, "user", message.strip());
            prompt.setContext(context == null ? null : JsonUtils.toJson(context));
            if (session.getTitle() == null) {
                session.setTitle(message.strip().lines().findFirst().orElse("").codePoints()
                    .limit(60).collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append).toString());
            }
        }
        Instant now = Instant.now();
        String attemptId = UUID.randomUUID().toString();
        prompt.setAttemptId(attemptId);
        prompt.setAttemptExpiresAt(now.plus(timeout).plusSeconds(5));
        messages.save(prompt);
        session.setUpdatedAt(now);

        var historyServices = new HashSet<String>();
        var historySubjects = new HashSet<String>();
        var historyEditServices = new HashSet<String>();
        var inaccessibleTurns = new HashSet<String>();
        var accessibleEditByTurn = new HashMap<String, Set<String>>();
        for (var turn : stored) {
            if (turn.answer() == null) continue;
            var scope = readScope(turn);
            if (!answerAccessible(turn, scope)) {
                inaccessibleTurns.add(turn.prompt().getId());
                continue;
            }
            accessibleEditByTurn.put(turn.prompt().getId(), scope.editServiceIds());
        }
        var outcomes = new ArrayList<Map<String, String>>();
        for (var proposal : proposals.findByConversationIdAndStatusNotOrderByCreatedAtAsc(
                id, AssistantProposalPO.Status.SUPERSEDED)) {
            if (inaccessibleTurns.contains(proposal.getTurnId())) continue;
            outcomes.add(outcome(proposal));
            historyEditServices.addAll(accessibleEditByTurn.getOrDefault(proposal.getTurnId(), Set.of()));
        }
        List<Map<String, String>> history = new ArrayList<>();
        if (!outcomes.isEmpty()) {
            history.add(Map.of("role", "system", "content",
                JsonUtils.toJson(outcomes.subList(Math.max(0, outcomes.size() - MAX_PROPOSAL_RECORDS), outcomes.size()))));
        }
        for (var turn : stored.reversed().stream().filter(item -> item.answer() != null).limit(9).toList().reversed()) {
            var scope = readScope(turn);
            if (!answerAccessible(turn, scope)) continue;
            historyServices.addAll(scope.serviceIds());
            historySubjects.addAll(scope.subjectIds());
            historyEditServices.addAll(scope.editServiceIds());
            history.add(Map.of("role", "user", "content", turn.prompt().getContent()));
            history.add(Map.of("role", "assistant", "content", turn.answer().getContent()));
        }
        history.add(Map.of("role", "user", "content", prompt.getContent()));
        return new StartedTurn(id, prompt.getId(), attemptId, session.getMode(), context, List.copyOf(history),
            new ReadScope(historyServices, historySubjects, historyEditServices));
    }

    /** What became of one proposal: the id of the object it created, or why its latest confirmation failed. */
    private static Map<String, String> outcome(AssistantProposalPO proposal) {
        var change = JsonUtils.fromJson(proposal.getDraft(), Proposal.class);
        Map<String, String> outcome = new LinkedHashMap<>();
        outcome.put("kind", change.kind());
        outcome.put("target", change.targetName());
        String status = switch (proposal.getStatus()) {
            case APPLIED -> "applied";
            case REJECTED -> "rejected";
            default -> proposal.getLastError() == null ? "pending" : "failed";
        };
        outcome.put("status", status);
        if (proposal.getResultId() != null) {
            outcome.put("created_id", proposal.getResultId());
        }
        if ("failed".equals(status)) {
            outcome.put("error", proposal.getLastError().startsWith(ErrorCode.SM_ASSISTANT_CONFLICT.name() + ":")
                ? STALE_TARGET : proposal.getLastError());
        }
        return outcome;
    }

    private void discardReply(Messages target) {
        proposals.transitionTurnProposals(target.prompt().getId(), AssistantProposalPO.Status.PENDING,
            AssistantProposalPO.Status.SUPERSEDED);
        if (target.answer() != null) {
            messages.delete(target.answer());
        }
    }

    private void discardLaterTurns(List<Messages> tail) {
        proposals.deleteByTurnIdsAndStatusNot(tail.stream().map(turn -> turn.prompt().getId()).toList(),
            AssistantProposalPO.Status.APPLIED);
        for (var turn : tail) {
            messages.delete(turn.prompt());
            if (turn.answer() != null) {
                messages.delete(turn.answer());
            }
        }
    }

    @Transactional
    public TurnResult finish(String userId, StartedTurn started, ChatReply reply) {
        var session = lock(userId, started.conversationId());
        if (Thread.currentThread().isInterrupted()) {
            throw new CancellationException("Assistant turn ended");
        }
        var stored = turns(session.getId());
        if (stored.isEmpty() || !matches(stored.getLast().prompt(), started) || stored.getLast().status() != RUNNING) {
            throw conflict();
        }
        var turn = stored.getLast();
        clearAttempt(turn.prompt());
        session.setUpdatedAt(Instant.now());
        if (!reply.llmConfigured()) {
            return new TurnResult(view(turn, currentProposals(started.turnId())), false);
        }

        if (turn.answer() != null) {
            discardReply(turn);
        }
        var answer = newMessage(session.getId(), "assistant", reply.reply());
        var subjects = new HashSet<>(started.historyScope().subjectIds());
        subjects.addAll(reply.referencedSubjects());
        var editServices = new HashSet<>(started.historyScope().editServiceIds());
        editServices.addAll(reply.editServiceIds());
        answer.setArtifacts(reply.artifacts().persisted(reply.trace(),
            new ReadScope(started.historyScope().serviceIds(), subjects, editServices)));
        messages.save(answer);
        for (Proposal draft : reply.proposals()) {
            var proposal = new AssistantProposalPO();
            proposal.setCreatedBy(userId);
            proposal.setConversationId(session.getId());
            proposal.setTurnId(started.turnId());
            proposal.setStatus(AssistantProposalPO.Status.PENDING);
            proposal.setDraft(JsonUtils.toJson(draft));
            proposals.save(proposal);
        }
        var finished = new Messages(turn.prompt(), answer);
        return new TurnResult(view(finished, currentProposals(started.turnId())), true);
    }

    @Transactional
    public String cancelActive(String userId, String id, String expectedAttemptId) {
        if (sessions.lockOwned(id, userId).isEmpty()) {
            return null;
        }
        return messages.findFirstBySessionIdAndRoleOrderByCreatedAtDesc(id, "user").map(prompt -> {
            String attemptId = prompt.getAttemptId();
            if (attemptId == null || expectedAttemptId != null && !expectedAttemptId.equals(attemptId)) {
                return null;
            }
            clearAttempt(prompt);
            return attemptId;
        }).orElse(null);
    }

    @Transactional(readOnly = true)
    public boolean isActive(String userId, StartedTurn started) {
        return messages.hasActiveAttempt(started.turnId(), started.conversationId(), userId, started.attemptId(), Instant.now());
    }

    @Transactional
    public void fail(String userId, StartedTurn started) {
        if (sessions.lockOwned(started.conversationId(), userId).isEmpty()) {
            return;
        }
        messages.findById(started.turnId()).filter(prompt -> matches(prompt, started)).ifPresent(this::clearAttempt);
    }

    private void clearAttempt(AssistantMessagePO prompt) {
        prompt.setAttemptId(null);
        prompt.setAttemptExpiresAt(null);
    }

    private boolean matches(AssistantMessagePO prompt, StartedTurn started) {
        return prompt.getId().equals(started.turnId()) && started.attemptId().equals(prompt.getAttemptId());
    }

    private ArrayList<Messages> turns(String id) {
        return turns(messages.findBySessionIdOrderByCreatedAtAsc(id));
    }

    private ArrayList<Messages> turns(List<AssistantMessagePO> ordered) {
        var turns = new ArrayList<Messages>();
        for (var message : ordered) {
            if ("user".equals(message.getRole())) {
                turns.add(new Messages(message, null));
            } else if ("assistant".equals(message.getRole()) && !turns.isEmpty() && turns.getLast().answer() == null) {
                turns.set(turns.size() - 1, new Messages(turns.getLast().prompt(), message));
            }
        }
        return turns;
    }

    private AssistantMessagePO newMessage(String id, String role, String content) {
        var message = new AssistantMessagePO();
        message.setSessionId(id);
        message.setRole(role);
        message.setContent(content);
        return message;
    }

    private List<SavedProposal> currentProposals(String turnId) {
        return proposals.findByTurnIdAndStatusNotOrderByCreatedAtAsc(turnId, AssistantProposalPO.Status.SUPERSEDED)
            .stream().map(this::view).toList();
    }

    private AssistantSessionPO owned(String userId, String id) {
        return sessions.findByIdAndCreatedBy(id, userId).orElseThrow(this::notFound);
    }

    private AssistantSessionPO lock(String userId, String id) {
        return sessions.lockOwned(id, userId).orElseThrow(this::notFound);
    }

    private DatiException notFound() {
        return new DatiException(ErrorCode.NOT_FOUND);
    }

    private DatiException conflict() {
        return new DatiException(ErrorCode.SM_ASSISTANT_CONFLICT);
    }

    private DatiException invalidDraft(String message) {
        return new DatiException(ErrorCode.SM_ASSISTANT_INVALID_DRAFT, message);
    }

    private Conversation view(AssistantSessionPO session) {
        return view(session, null);
    }

    private Conversation view(AssistantSessionPO session, QuestionMatch match) {
        var updated = session.getUpdatedAt();
        return new Conversation(session.getId(), session.getTitle(), updated == null ? null : updated.toString(),
            session.getMode(), match);
    }

    private Turn view(Messages turn, List<SavedProposal> saved) {
        var answer = turn.answer();
        var persisted = answer == null ? null : answer.getArtifacts();
        var artifacts = persisted == null ? AssistantArtifacts.EMPTY : persisted.view();
        var scope = answer == null ? ReadScope.EMPTY : readScope(turn);
        boolean accessible = answer == null || answerAccessible(turn, scope);
        if (answer != null && !accessible) {
            String denied = ResourceBundle.getBundle("ErrorCodeMessages", LocaleContextHolder.getLocale())
                .getString("assistant.answerRestricted");
            return new Turn(turn.prompt().getId(), turn.prompt().getContent(), denied, turn.status(), List.of(),
                new AssistantArtifacts(List.of(), List.of(), artifacts.queries()), answer.getId(),
                answer.getFeedback(), AssistantTrace.EMPTY, false);
        }
        boolean gapReportable = gapReportable(turn.prompt(), answer, turn.status(), accessible);
        return new Turn(turn.prompt().getId(), turn.prompt().getContent(),
            answer == null ? null : answer.getContent(), turn.status(), saved, artifacts,
            answer == null ? null : answer.getId(), answer == null ? null : answer.getFeedback(),
            persisted == null || persisted.trace() == null ? AssistantTrace.EMPTY : persisted.trace(),
            gapReportable);
    }

    private ReadScope readScope(Messages turn) {
        var artifacts = turn.answer().getArtifacts();
        var persisted = artifacts == null ? ReadScope.EMPTY : artifacts.readScope();
        var services = new HashSet<>(persisted.serviceIds());
        var subjects = new HashSet<>(persisted.subjectIds());
        var edits = new HashSet<>(persisted.editServiceIds());
        var context = contextOf(turn.prompt());
        if (context != null) {
            if (context.mcpServiceId() != null) services.add(context.mcpServiceId());
            if (context.subjectId() != null) subjects.add(context.subjectId());
        }
        if (artifacts != null) {
            artifacts.sources().forEach(source -> {
                if (source.subjectId() != null) subjects.add(source.subjectId());
            });
            artifacts.queries().forEach(query -> {
                if (query.serviceId() != null) services.add(query.serviceId());
                if (query.subjectId() != null) subjects.add(query.subjectId());
            });
        }
        return new ReadScope(services, subjects, edits);
    }

    private boolean answerAccessible(Messages turn, ReadScope scope) {
        var artifacts = turn.answer().getArtifacts();
        if (artifacts != null && ((!artifacts.results().isEmpty() && artifacts.queries().isEmpty())
            || artifacts.sources().stream().anyMatch(source -> source.subjectId() == null)
            || artifacts.queries().stream().anyMatch(query -> query.serviceId() == null || query.subjectId() == null
                // SQL over tables outside every subject could only be run by an administrator.
                && !(query.kind() == QueryKind.sql && permissions.isAdmin(RequestContext.getUser()))))) {
            return false;
        }
        return AssistantToolScope.canRead(scope, permissions);
    }

    private Messages replyTurn(String sessionId, String replyId) {
        return turns(sessionId).stream()
            .filter(item -> item.answer() != null && replyId.equals(item.answer().getId()))
            .findFirst().orElse(null);
    }

    private boolean gapReportable(AssistantMessagePO prompt, AssistantMessagePO answer, Status status,
                                  boolean accessible) {
        String serviceId = contextServiceId(prompt);
        if (serviceId == null || !permissions.canMcpService(serviceId, Permission.VIEW)) {
            return false;
        }
        if (status == SUCCEEDED && answer != null) {
            return accessible;
        }
        return status == FAILED && answer == null;
    }

    private static AssistantPageContext contextOf(AssistantMessagePO prompt) {
        if (prompt == null || prompt.getContext() == null || prompt.getContext().isBlank()) {
            return null;
        }
        return JsonUtils.fromJson(prompt.getContext(), AssistantPageContext.class);
    }

    private static String contextServiceId(AssistantMessagePO prompt) {
        var context = contextOf(prompt);
        if (context == null || context.mcpServiceId() == null || context.mcpServiceId().isBlank()) {
            return null;
        }
        return context.mcpServiceId();
    }

    private SavedProposal view(AssistantProposalPO proposal) {
        return SavedProposal.of(proposal, registry);
    }
}
