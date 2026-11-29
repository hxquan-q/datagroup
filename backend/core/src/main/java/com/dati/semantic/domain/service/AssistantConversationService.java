package com.dati.semantic.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.JsonUtils;
import com.dati.semantic.domain.model.AssistantArtifacts;
import com.dati.semantic.domain.model.AssistantArtifacts.QueryReference;
import com.dati.semantic.domain.model.AssistantPageContext;
import com.dati.semantic.domain.service.AssistantChatService.ChatReply;
import com.dati.semantic.domain.service.AssistantChatService.Proposal;
import com.dati.semantic.repository.dao.AssistantConversationDAO;
import com.dati.semantic.repository.dao.AssistantProposalDAO;
import com.dati.semantic.repository.dao.AssistantTurnDAO;
import com.dati.semantic.repository.po.AssistantConversationPO;
import com.dati.semantic.repository.po.AssistantProposalPO;
import com.dati.semantic.repository.po.AssistantTurnPO;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static com.dati.semantic.repository.po.AssistantTurnPO.Status.FAILED;
import static com.dati.semantic.repository.po.AssistantTurnPO.Status.RUNNING;
import static com.dati.semantic.repository.po.AssistantTurnPO.Status.SUCCEEDED;

@Service
public class AssistantConversationService {

    public record Conversation(String id, String title, String updatedAt) {}
    public record ConversationDetail(Conversation conversation, List<Turn> turns) {}
    public record Turn(String id, String message, String reply, AssistantTurnPO.Status status,
                       List<SavedProposal> proposals, AssistantArtifacts artifacts) {}
    public record StartedTurn(String conversationId, String turnId, Instant startedAt,
                              AssistantPageContext context, List<Map<String, String>> history) {}
    public record TurnResult(Turn turn, boolean llmConfigured) {}
    public record SavedProposal(String id, AssistantProposalPO.Status status, Proposal change) {}

    private final AssistantConversationDAO conversations;
    private final AssistantTurnDAO turns;
    private final AssistantProposalDAO proposals;

    public AssistantConversationService(AssistantConversationDAO conversations, AssistantTurnDAO turns,
                                        AssistantProposalDAO proposals) {
        this.conversations = conversations;
        this.turns = turns;
        this.proposals = proposals;
    }

    @Transactional
    public Conversation create(String userId) {
        var conversation = new AssistantConversationPO();
        conversation.setCreatedBy(userId);
        conversation.setLastActivity(Instant.now());
        return view(conversations.save(conversation));
    }

    @Transactional(readOnly = true)
    public List<Conversation> list(String userId) {
        return conversations.findByCreatedByOrderByLastActivityDesc(userId).stream().map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public ConversationDetail read(String userId, String id) {
        var conversation = conversations.findByIdAndCreatedBy(id, userId).orElseThrow(this::notFound);
        var byTurn = proposals.findByConversationIdOrderByCreatedAtAsc(id).stream()
            .filter(p -> p.getStatus() != AssistantProposalPO.Status.SUPERSEDED)
            .collect(Collectors.groupingBy(AssistantProposalPO::getTurnId,
                Collectors.mapping(this::view, Collectors.toList())));
        return new ConversationDetail(view(conversation), turns.findByConversationIdOrderByCreatedAtAscIdAsc(id)
            .stream().map(turn -> view(turn, byTurn.getOrDefault(turn.getId(), List.of()))).toList());
    }

    @Transactional(readOnly = true)
    public QueryReference queryReference(String userId, String conversationId, String turnId, String queryId) {
        conversations.findByIdAndCreatedBy(conversationId, userId).orElseThrow(this::notFound);
        var turn = turns.findById(turnId).filter(item -> item.getConversationId().equals(conversationId))
            .orElseThrow(this::notFound);
        if (turn.getArtifacts() == null) throw notFound();
        return turn.getArtifacts().queries().stream().filter(query -> query.id().equals(queryId))
            .findFirst().orElseThrow(this::notFound);
    }

    @Transactional
    public Conversation rename(String userId, String id, String title) {
        if (title == null || title.isBlank() || title.length() > 200) {
            throw new DatiException(ErrorCode.SM_ASSISTANT_INVALID_DRAFT, "invalid conversation title");
        }
        var conversation = lock(userId, id);
        conversation.setTitle(title.strip());
        return view(conversation);
    }

    @Transactional
    public void delete(String userId, String id) {
        var conversation = lock(userId, id);
        if (turns.findFirstByConversationIdOrderByCreatedAtDescIdDesc(id).filter(this::active).isPresent()) {
            throw new DatiException(ErrorCode.SM_ASSISTANT_CONFLICT);
        }
        proposals.deleteByConversationIdAndStatusNot(id, AssistantProposalPO.Status.APPLIED);
        turns.deleteByConversationId(id);
        conversations.delete(conversation);
    }

    @Transactional
    public StartedTurn start(String userId, String id, String message, boolean retry, AssistantPageContext context) {
        var conversation = lock(userId, id);
        var last = turns.findFirstByConversationIdOrderByCreatedAtDescIdDesc(id);
        if (last.filter(this::active).isPresent()) throw new DatiException(ErrorCode.SM_ASSISTANT_CONFLICT);
        List<AssistantTurnPO> previous = turns.findTop11ByConversationIdAndStatusOrderByCreatedAtDescIdDesc(id, SUCCEEDED);
        AssistantTurnPO turn;
        if (retry) {
            turn = last.orElseThrow(this::notFound);
            if (message != null) throw new DatiException(ErrorCode.SM_ASSISTANT_INVALID_DRAFT, "retry cannot include a message");
            context = turn.getContext() == null ? null : JsonUtils.fromJson(turn.getContext(), AssistantPageContext.class);
        } else {
            if (message == null || message.isBlank() || message.length() > 8_000) {
                throw new DatiException(ErrorCode.SM_ASSISTANT_INVALID_DRAFT, "invalid assistant message");
            }
            turn = new AssistantTurnPO();
            turn.setConversationId(id);
            turn.setCreatedBy(userId);
            turn.setPrompt(message.strip());
            turn.setContext(context == null ? null : JsonUtils.toJson(context));
            if (conversation.getTitle() == null) {
                conversation.setTitle(message.strip().lines().findFirst().orElse("").codePoints()
                    .limit(80).collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append).toString());
            }
        }
        turn.setStatus(RUNNING);
        turn.setStartedAt(Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MILLIS));
        conversation.setLastActivity(turn.getStartedAt());
        turns.save(turn);

        List<Map<String, String>> history = new ArrayList<>();
        previous.stream().filter(item -> !item.getId().equals(turn.getId())).limit(9).toList().reversed()
            .forEach(item -> {
                history.add(Map.of("role", "user", "content", item.getPrompt()));
                history.add(Map.of("role", "assistant", "content", item.getReply()));
            });
        history.add(Map.of("role", "user", "content", turn.getPrompt()));
        return new StartedTurn(id, turn.getId(), turn.getStartedAt(), context, List.copyOf(history));
    }

    @Transactional
    public TurnResult finish(String userId, StartedTurn started, ChatReply reply) {
        var conversation = lock(userId, started.conversationId());
        var turn = running(started);
        conversation.setLastActivity(Instant.now());
        if (!reply.llmConfigured()) {
            turn.setStatus(failureStatus(turn));
            return new TurnResult(view(turn, currentProposals(turn)), false);
        }
        if (turn.getArtifacts() != null) {
            proposals.transitionTurnProposals(turn.getId(), AssistantProposalPO.Status.PENDING,
                AssistantProposalPO.Status.SUPERSEDED);
        }
        turn.setReply(reply.reply());
        turn.setArtifacts(reply.artifacts().persisted());
        turn.setStatus(SUCCEEDED);
        for (Proposal draft : reply.proposals()) {
            var proposal = new AssistantProposalPO();
            proposal.setCreatedBy(userId);
            proposal.setConversationId(conversation.getId());
            proposal.setTurnId(turn.getId());
            proposal.setStatus(AssistantProposalPO.Status.PENDING);
            proposal.setDraft(JsonUtils.toJson(draft));
            proposals.save(proposal);
        }
        return new TurnResult(new Turn(turn.getId(), turn.getPrompt(), turn.getReply(), turn.getStatus(),
            currentProposals(turn), reply.artifacts()), true);
    }

    @Transactional
    public void fail(String userId, StartedTurn started) {
        if (conversations.lockOwned(started.conversationId(), userId).isEmpty()) return;
        turns.findById(started.turnId()).filter(turn -> sameAttempt(turn, started))
            .ifPresent(turn -> turn.setStatus(failureStatus(turn)));
    }

    private AssistantTurnPO running(StartedTurn started) {
        return turns.findById(started.turnId()).filter(turn -> sameAttempt(turn, started))
            .orElseThrow(() -> new DatiException(ErrorCode.SM_ASSISTANT_CONFLICT));
    }

    private boolean sameAttempt(AssistantTurnPO turn, StartedTurn started) {
        return turn.getStatus() == RUNNING && turn.getStartedAt().equals(started.startedAt());
    }

    private boolean active(AssistantTurnPO turn) {
        return turn.getStatus() == RUNNING && turn.getStartedAt()
            .plus(AssistantChatService.TURN_TIMEOUT).plusSeconds(5).isAfter(Instant.now());
    }

    private AssistantTurnPO.Status failureStatus(AssistantTurnPO turn) {
        return turn.getArtifacts() == null ? FAILED : SUCCEEDED;
    }

    private List<SavedProposal> currentProposals(AssistantTurnPO turn) {
        return proposals.findByTurnIdAndStatusNotOrderByCreatedAtAsc(turn.getId(), AssistantProposalPO.Status.SUPERSEDED)
            .stream().map(this::view).toList();
    }

    private AssistantConversationPO lock(String userId, String id) {
        return conversations.lockOwned(id, userId).orElseThrow(this::notFound);
    }

    private DatiException notFound() {
        return new DatiException(ErrorCode.NOT_FOUND);
    }

    private Conversation view(AssistantConversationPO conversation) {
        return new Conversation(conversation.getId(), conversation.getTitle(), conversation.getLastActivity().toString());
    }

    private Turn view(AssistantTurnPO turn, List<SavedProposal> saved) {
        var status = turn.getStatus() == RUNNING && !active(turn) ? failureStatus(turn) : turn.getStatus();
        return new Turn(turn.getId(), turn.getPrompt(), turn.getReply(), status, saved,
            turn.getArtifacts() == null ? AssistantArtifacts.EMPTY : turn.getArtifacts().view());
    }

    private SavedProposal view(AssistantProposalPO proposal) {
        return new SavedProposal(proposal.getId(), proposal.getStatus(), JsonUtils.fromJson(proposal.getDraft(), Proposal.class));
    }
}
