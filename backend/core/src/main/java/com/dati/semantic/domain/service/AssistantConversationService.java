package com.dati.semantic.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.JsonUtils;
import com.dati.semantic.domain.model.AssistantArtifacts;
import com.dati.semantic.domain.model.AssistantArtifacts.QueryReference;
import com.dati.semantic.domain.model.AssistantPageContext;
import com.dati.semantic.domain.service.AssistantChatService.ChatReply;
import com.dati.semantic.domain.service.AssistantChatService.Proposal;
import com.dati.semantic.repository.dao.AssistantSessionDAO;
import com.dati.semantic.repository.dao.AssistantProposalDAO;
import com.dati.semantic.repository.dao.AssistantMessageDAO;
import com.dati.semantic.repository.po.AssistantSessionPO;
import com.dati.semantic.repository.po.AssistantProposalPO;
import com.dati.semantic.repository.po.AssistantMessagePO;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static com.dati.semantic.domain.service.AssistantConversationService.Status.FAILED;
import static com.dati.semantic.domain.service.AssistantConversationService.Status.RUNNING;
import static com.dati.semantic.domain.service.AssistantConversationService.Status.SUCCEEDED;

@Service
public class AssistantConversationService {

    public enum Status { FAILED, RUNNING, SUCCEEDED }

    public record Conversation(String id, String title, String updatedAt) {}
    public record ConversationDetail(Conversation conversation, List<Turn> turns) {}
    public record Turn(String id, String message, String reply, Status status,
                       List<SavedProposal> proposals, AssistantArtifacts artifacts) {}
    public record StartedTurn(String conversationId, String turnId, Instant expiresAt,
                              AssistantPageContext context, List<Map<String, String>> history) {}
    public record TurnResult(Turn turn, boolean llmConfigured) {}
    public record SavedProposal(String id, AssistantProposalPO.Status status, Proposal change) {}

    private record Messages(AssistantMessagePO prompt, AssistantMessagePO answer) {
        Status status() {
            if (prompt.getAttemptExpiresAt() != null && prompt.getAttemptExpiresAt().isAfter(Instant.now())) return RUNNING;
            return answer == null ? FAILED : SUCCEEDED;
        }
    }

    private final AssistantSessionDAO sessions;
    private final AssistantMessageDAO messages;
    private final AssistantProposalDAO proposals;

    public AssistantConversationService(AssistantSessionDAO sessions, AssistantMessageDAO messages,
                                        AssistantProposalDAO proposals) {
        this.sessions = sessions;
        this.messages = messages;
        this.proposals = proposals;
    }

    @Transactional
    public Conversation create(String userId) {
        var session = new AssistantSessionPO();
        session.setCreatedBy(userId);
        return view(sessions.save(session));
    }

    @Transactional(readOnly = true)
    public List<Conversation> list(String userId) {
        return sessions.findNonEmptyByCreatedByOrderByUpdatedAtDesc(userId).stream().map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public ConversationDetail read(String userId, String id) {
        var session = owned(userId, id);
        var byTurn = proposals.findByConversationIdOrderByCreatedAtAsc(id).stream()
            .filter(p -> p.getStatus() != AssistantProposalPO.Status.SUPERSEDED)
            .collect(Collectors.groupingBy(AssistantProposalPO::getTurnId,
                Collectors.mapping(this::view, Collectors.toList())));
        return new ConversationDetail(view(session), turns(id).stream()
            .map(turn -> view(turn, byTurn.getOrDefault(turn.prompt().getId(), List.of()))).toList());
    }

    @Transactional(readOnly = true)
    public QueryReference queryReference(String userId, String id, String turnId, String queryId) {
        owned(userId, id);
        var turn = turns(id).stream().filter(item -> item.prompt().getId().equals(turnId)).findFirst()
            .orElseThrow(this::notFound);
        return artifacts(turn).queries().stream().filter(query -> query.id().equals(queryId))
            .findFirst().orElseThrow(this::notFound);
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
    public StartedTurn start(String userId, String id, String message, boolean retry, AssistantPageContext context,
                             Duration timeout) {
        var session = lock(userId, id);
        var stored = turns(id);
        Messages last = stored.isEmpty() ? null : stored.getLast();
        if (last != null && last.status() == RUNNING) throw conflict();

        AssistantMessagePO prompt;
        if (retry) {
            if (last == null) throw notFound();
            if (message != null) throw new DatiException(ErrorCode.SM_ASSISTANT_INVALID_DRAFT, "retry cannot include a message");
            prompt = last.prompt();
            context = prompt.getContext() == null ? null : JsonUtils.fromJson(prompt.getContext(), AssistantPageContext.class);
            stored.removeLast();
        } else {
            if (message == null || message.isBlank() || message.length() > 8_000) {
                throw new DatiException(ErrorCode.SM_ASSISTANT_INVALID_DRAFT, "invalid assistant message");
            }
            prompt = newMessage(id, "user", message.strip());
            prompt.setContext(context == null ? null : JsonUtils.toJson(context));
            if (session.getTitle() == null) {
                session.setTitle(message.strip().lines().findFirst().orElse("").codePoints()
                    .limit(60).collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append).toString());
            }
        }
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        var expiry = now.plus(timeout).plusSeconds(5);
        prompt.setAttemptExpiresAt(expiry);
        messages.save(prompt);
        session.setUpdatedAt(now);

        List<Map<String, String>> history = new ArrayList<>();
        stored.reversed().stream().filter(turn -> turn.answer() != null).limit(9).toList().reversed().forEach(turn -> {
            history.add(Map.of("role", "user", "content", turn.prompt().getContent()));
            history.add(Map.of("role", "assistant", "content", turn.answer().getContent()));
        });
        history.add(Map.of("role", "user", "content", prompt.getContent()));
        return new StartedTurn(id, prompt.getId(), expiry, context, List.copyOf(history));
    }

    @Transactional
    public TurnResult finish(String userId, StartedTurn started, ChatReply reply) {
        var session = lock(userId, started.conversationId());
        var stored = turns(session.getId());
        if (stored.isEmpty() || !matches(stored.getLast().prompt(), started)) throw conflict();
        var turn = stored.getLast();
        turn.prompt().setAttemptExpiresAt(null);
        session.setUpdatedAt(Instant.now());
        if (!reply.llmConfigured()) return new TurnResult(view(turn, currentProposals(started.turnId())), false);

        var answer = turn.answer();
        if (answer == null) {
            answer = newMessage(session.getId(), "assistant", reply.reply());
        } else {
            proposals.transitionTurnProposals(started.turnId(), AssistantProposalPO.Status.PENDING,
                AssistantProposalPO.Status.SUPERSEDED);
            answer.setContent(reply.reply());
        }
        answer.setArtifacts(reply.artifacts().persisted());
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
        return new TurnResult(new Turn(started.turnId(), turn.prompt().getContent(), answer.getContent(), SUCCEEDED,
            currentProposals(started.turnId()), reply.artifacts()), true);
    }

    @Transactional
    public void fail(String userId, StartedTurn started) {
        if (sessions.lockOwned(started.conversationId(), userId).isEmpty()) return;
        messages.findById(started.turnId()).filter(prompt -> matches(prompt, started))
            .ifPresent(prompt -> prompt.setAttemptExpiresAt(null));
    }

    private boolean matches(AssistantMessagePO prompt, StartedTurn started) {
        return prompt.getId().equals(started.turnId()) && started.expiresAt().equals(prompt.getAttemptExpiresAt());
    }

    private ArrayList<Messages> turns(String id) {
        var turns = new ArrayList<Messages>();
        for (var message : messages.findBySessionIdOrderByCreatedAtAsc(id)) {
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

    private Conversation view(AssistantSessionPO session) {
        var updated = session.getUpdatedAt();
        return new Conversation(session.getId(), session.getTitle(), updated == null ? null : updated.toString());
    }

    private Turn view(Messages turn, List<SavedProposal> saved) {
        return new Turn(turn.prompt().getId(), turn.prompt().getContent(),
            turn.answer() == null ? null : turn.answer().getContent(), turn.status(), saved, artifacts(turn));
    }

    private AssistantArtifacts artifacts(Messages turn) {
        return turn.answer() == null || turn.answer().getArtifacts() == null
            ? AssistantArtifacts.EMPTY : turn.answer().getArtifacts().view();
    }

    private SavedProposal view(AssistantProposalPO proposal) {
        return new SavedProposal(proposal.getId(), proposal.getStatus(), JsonUtils.fromJson(proposal.getDraft(), Proposal.class));
    }
}
