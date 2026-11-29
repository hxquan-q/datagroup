package com.dati.semantic.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.semantic.domain.model.AssistantArtifacts;
import com.dati.semantic.domain.model.AssistantArtifacts.QueryResult;
import com.dati.semantic.domain.model.AssistantArtifacts.QueryReference;
import com.dati.semantic.domain.model.AssistantArtifacts.Source;
import com.dati.semantic.domain.service.AssistantChatService.ChatReply;
import com.dati.semantic.domain.service.AssistantChatService.Proposal;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;

@DataJpaTest
@ActiveProfiles("test")
@Import({AssistantConversationService.class, AssistantProposalService.class})
class AssistantConversationServiceTest {
    @Autowired
    private AssistantConversationService service;
    @Autowired
    private AssistantProposalService proposalService;
    @Autowired
    private com.dati.semantic.repository.dao.AssistantProposalDAO proposals;
    @Autowired
    private jakarta.persistence.EntityManager entityManager;
    @MockitoBean
    private AssistantChatService chat;

    @Test
    void proposalDecisionsUseTheStoredChangeAndKeepApplicationAudit() {
        var conversation = service.create("alice");
        var turn = service.start("alice", conversation.id(), "Change FPY", false, null, java.time.Duration.ofSeconds(90));
        var draft = new Proposal("metric", "m1", "FPY", "description", "old", "new", "test", "v1");
        var saved = service.finish("alice", turn, new ChatReply("Drafted", List.of(draft, draft), true, AssistantArtifacts.EMPTY));
        String applied = saved.turn().proposals().getFirst().id();
        String rejected = saved.turn().proposals().getLast().id();

        assertThatThrownBy(() -> proposalService.decide("bob", applied, true)).isInstanceOf(DatiException.class);
        assertThat(proposalService.decide("alice", applied, true).status().name()).isEqualTo("APPLIED");
        assertThat(proposalService.decide("alice", rejected, false).status().name()).isEqualTo("REJECTED");
        verify(chat).applyProposal(draft);
        service.delete("alice", conversation.id());
        assertThat(proposals.findById(applied)).hasValueSatisfying(item -> {
            assertThat(item.getDecidedBy()).isEqualTo("alice");
            assertThat(item.getDecidedAt()).isNotNull();
        });
    }

    @Test
    void conversationIsOwnedAndASecondTurnReceivesPersistedHistory() {
        var conversation = service.create("alice");
        var first = service.start("alice", conversation.id(), "Find yield", false, null, java.time.Duration.ofSeconds(90));
        var query = new QueryReference("query", "service", Map.of("metric", "m1"));
        var artifacts = new AssistantArtifacts(List.of(new Source("metric", "m1", "Yield", "s1")),
            List.of(new QueryResult(List.of("yield"), List.of(List.of(17)), false)), List.of(query));
        assertThat(service.finish("alice", first, new ChatReply("Found yield", List.of(), true, artifacts)).turn().artifacts())
            .isEqualTo(artifacts);
        entityManager.flush();
        entityManager.clear();
        assertThat(service.read("alice", conversation.id()).turns()).singleElement()
            .satisfies(turn -> assertThat(turn.artifacts()).isEqualTo(artifacts.persisted().view()));
        assertThat(service.queryReference("alice", conversation.id(), first.turnId(), "query")).isEqualTo(query);
        assertThatThrownBy(() -> service.queryReference("bob", conversation.id(), first.turnId(), "query"))
            .isInstanceOf(DatiException.class);
        service.rename("alice", conversation.id(), "Yield investigation");

        assertThat(service.list("alice")).singleElement().satisfies(item ->
            assertThat(item.title()).isEqualTo("Yield investigation"));
        assertThat(service.list("bob")).isEmpty();
        assertThatThrownBy(() -> service.read("bob", conversation.id())).isInstanceOf(DatiException.class);

        var second = service.start("alice", conversation.id(), "Inspect it", false, null, java.time.Duration.ofSeconds(90));
        assertThat(second.history()).extracting(message -> message.get("content"))
            .containsExactly("Find yield", "Found yield", "Inspect it");
    }

    @Test
    void aFailedReplacementKeepsTheAnswerAndProposalsUntilASuccessfulRetry() {
        var conversation = service.create("alice");
        var first = service.start("alice", conversation.id(), "Find yield", false, null, java.time.Duration.ofSeconds(90));
        var draft = new Proposal("metric", "m1", "FPY", "description", "old", "new", "test", "v1");
        var original = new AssistantArtifacts(List.of(new Source("metric", "m1", "Yield", "s1")), List.of(), List.of());
        var result = service.finish("alice", first, new ChatReply("Original", List.of(draft, draft, draft), true, original));
        var pending = result.turn().proposals().get(0).id();
        var applied = result.turn().proposals().get(1).id();
        var rejected = result.turn().proposals().get(2).id();
        proposalService.decide("alice", applied, true);
        proposalService.decide("alice", rejected, false);

        var retry = service.start("alice", conversation.id(), null, true, null, java.time.Duration.ofSeconds(90));
        service.fail("alice", retry);
        assertThat(service.read("alice", conversation.id()).turns()).singleElement().satisfies(turn -> {
            assertThat(turn.reply()).isEqualTo("Original");
            assertThat(turn.artifacts()).isEqualTo(original);
            assertThat(turn.proposals()).hasSize(3);
        });

        var replacement = service.start("alice", conversation.id(), null, true, null, java.time.Duration.ofSeconds(90));
        var replaced = service.finish("alice", replacement, new ChatReply("Replacement", List.of(), true, AssistantArtifacts.EMPTY));
        assertThat(replaced.turn().reply()).isEqualTo("Replacement");
        assertThat(replaced.turn().proposals()).extracting(proposal -> proposal.id()).containsExactlyInAnyOrder(applied, rejected);
        entityManager.flush();
        entityManager.clear();
        assertThat(proposals.findById(pending).orElseThrow().getStatus().name()).isEqualTo("SUPERSEDED");
    }

    @Test
    void retryReusesTheLastPromptWithoutAddingADuplicateTurn() {
        var conversation = service.create("alice");
        var first = service.start("alice", conversation.id(), "Find yield", false, null, java.time.Duration.ofSeconds(90));
        service.fail("alice", first);

        var retry = service.start("alice", conversation.id(), null, true, null, java.time.Duration.ofSeconds(90));
        assertThat(retry.turnId()).isEqualTo(first.turnId());
        service.finish("alice", retry, new ChatReply("Found it", List.of(), true, AssistantArtifacts.EMPTY));
        assertThat(service.read("alice", conversation.id()).turns()).hasSize(1);
        service.delete("alice", conversation.id());
        assertThat(service.list("alice")).isEmpty();
    }
}
