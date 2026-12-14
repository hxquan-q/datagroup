package com.dati.semantic.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.JsonUtils;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.model.AssistantMode;
import com.dati.semantic.domain.model.AssistantPageContext;
import com.dati.semantic.domain.model.AssistantSecret;
import com.dati.semantic.domain.model.AssistantTrace;
import com.dati.semantic.repository.po.AssistantMessagePO.Feedback;
import com.dati.semantic.repository.po.AssistantProposalPO;
import com.dati.semantic.domain.model.AssistantArtifacts;
import com.dati.semantic.domain.model.AssistantArtifacts.QueryResult;
import com.dati.semantic.domain.model.AssistantArtifacts.QueryReference;
import com.dati.semantic.domain.model.AssistantArtifacts.Source;
import com.dati.semantic.domain.service.AssistantChatService.ChatReply;
import com.dati.semantic.domain.service.AssistantChatService.Proposal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DataJpaTest
@ActiveProfiles("test")
@Import({AssistantConversationService.class, AssistantProposalService.class})
class AssistantConversationServiceTest {
    private static final Duration TIMEOUT = Duration.ofSeconds(90);

    @Autowired
    private AssistantConversationService service;
    @Autowired
    private AssistantProposalService proposalService;
    @Autowired
    private com.dati.semantic.repository.dao.AssistantProposalDAO proposals;
    @Autowired
    private jakarta.persistence.EntityManager entityManager;
    @MockitoBean
    private AssistantProposalRegistry registry;
    @MockitoBean
    private PermissionService permissions;

    @Test
    void proposalDecisionsUseTheStoredChangeAndKeepApplicationAudit() {
        var conversation = service.create("alice", AssistantMode.chat);
        var turn = service.start("alice", conversation.id(), "Change FPY", false, null, null, TIMEOUT);
        var draft = new Proposal("metric", "m1", "FPY", "description", "old", "new", "test", "v1");
        var saved = service.finish("alice", turn, new ChatReply("Drafted", List.of(draft, draft), true, AssistantArtifacts.EMPTY, AssistantTrace.EMPTY));
        String applied = saved.turn().proposals().getFirst().id();
        String rejected = saved.turn().proposals().getLast().id();
        assertThat(service.read("alice", conversation.id()).turns()).singleElement()
            .satisfies(item -> assertThat(item.proposals()).containsExactlyElementsOf(saved.turn().proposals()));

        assertThatThrownBy(() -> proposalService.decide("bob", applied, true, null)).isInstanceOf(DatiException.class);
        assertThat(proposalService.decide("alice", applied, true, null).status().name()).isEqualTo("APPLIED");
        assertThat(proposalService.decide("alice", rejected, false, null).status().name()).isEqualTo("REJECTED");
        verify(registry).apply(draft, null);
        service.delete("alice", conversation.id());
        assertThat(proposals.findById(applied)).hasValueSatisfying(item -> {
            assertThat(item.getDecidedBy()).isEqualTo("alice");
            assertThat(item.getDecidedAt()).isNotNull();
        });
    }

    @Test
    void anAppliedCreateStoresTheNewIdAndTheNextTurnTellsTheModel() {
        var conversation = service.create("alice", AssistantMode.platform);
        var turn = service.start("alice", conversation.id(), "Create a sales subject and a provider", false, null, null, TIMEOUT);
        var subject = new Proposal("subject_create", "ds-1", "Sales", "create", "", "{\"name\":\"Sales\"}", "asked", "new");
        var provider = new Proposal("provider_create", "providers", "DeepSeek", "create", "", "{\"name\":\"DeepSeek\"}", "asked", "new");
        var term = new Proposal("term_delete", "term-1", "FPY", "delete", "FPY", "DELETE", "asked", "v1");
        when(registry.secret("provider_create")).thenReturn(AssistantSecret.api_key);
        var drafted = service.finish("alice", turn, new ChatReply("Drafted three changes", List.of(subject, provider, term), true,
            AssistantArtifacts.EMPTY, AssistantTrace.EMPTY)).turn().proposals();
        assertThat(drafted).extracting(AssistantConversationService.SavedProposal::secret)
            .containsExactly(null, AssistantSecret.api_key, null);
        when(registry.apply(subject, "ignored-by-subjects")).thenReturn("subject-new");

        var applied = proposalService.decide("alice", drafted.getFirst().id(), true, "ignored-by-subjects");
        proposalService.decide("alice", drafted.getLast().id(), false, null);

        assertThat(applied.resultId()).isEqualTo("subject-new");
        assertThat(proposals.findById(drafted.getFirst().id()).orElseThrow().getResultId()).isEqualTo("subject-new");
        assertThat(service.read("alice", conversation.id()).turns().getFirst().proposals().getFirst().resultId())
            .isEqualTo("subject-new");
        var next = service.start("alice", conversation.id(), "Add tables to it", false, null, null, TIMEOUT);
        assertThat(next.history().getFirst()).containsEntry("role", "system").containsEntry("content", """
            [{"kind":"subject_create","target":"Sales","status":"applied","created_id":"subject-new"},\
            {"kind":"provider_create","target":"DeepSeek","status":"pending"},\
            {"kind":"term_delete","target":"FPY","status":"rejected"}]""");
        assertThat(next.history().get(2)).containsEntry("role", "assistant")
            .containsEntry("content", "Drafted three changes");
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void aConflictedConfirmationTellsTheModelTheTargetChanged() {
        var conversation = service.create("alice", AssistantMode.platform);
        try {
            var turn = service.start("alice", conversation.id(), "Publish the service", false, null, null, TIMEOUT);
            var publish = new Proposal("mcp_publish", "svc-1", "Sales", "publish", "{}", "{}", "asked", "v1");
            var drafted = service.finish("alice", turn, new ChatReply("Drafted", List.of(publish), true,
                AssistantArtifacts.EMPTY, AssistantTrace.EMPTY)).turn().proposals();
            when(registry.apply(publish, null)).thenThrow(new DatiException(ErrorCode.SM_ASSISTANT_CONFLICT));
            assertThatThrownBy(() -> proposalService.decide("alice", drafted.getFirst().id(), true, null))
                .isInstanceOf(DatiException.class);

            var next = service.start("alice", conversation.id(), "Did it publish?", false, null, null, TIMEOUT);
            var record = JsonUtils.parseJson(next.history().getFirst().get("content")).get(0);
            assertThat(record.path("status").asText()).isEqualTo("failed");
            assertThat(record.path("error").asText()).isEqualTo(AssistantConversationService.STALE_TARGET);
            assertThat(service.read("alice", conversation.id()).turns().getFirst().proposals().getFirst().lastError())
                .startsWith("SM_ASSISTANT_CONFLICT:");
            service.finish("alice", next, new ChatReply("It changed", List.of(), true,
                AssistantArtifacts.EMPTY, AssistantTrace.EMPTY));
        } finally {
            service.delete("alice", conversation.id());
        }
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void aFailedConfirmationStaysPendingWithItsErrorUntilTheNextDecision() {
        var conversation = service.create("alice", AssistantMode.platform);
        try {
            var turn = service.start("alice", conversation.id(), "Connect MES and sync it", false, null, null, TIMEOUT);
            var connect = new Proposal("datasource_create", "datasources", "MES", "create", "", "{\"name\":\"MES\"}", "asked", "new");
            var sync = new Proposal("metadata_sync", "ds-1", "MES", "sync", "", "MES", "asked", "new");
            var drafted = service.finish("alice", turn, new ChatReply("Drafted", List.of(connect, sync), true,
                AssistantArtifacts.EMPTY, AssistantTrace.EMPTY)).turn().proposals();
            var refused = new DatiException(ErrorCode.DS_CONNECTION_FAILED, "db.example:3306");
            when(registry.apply(connect, "wrong")).thenThrow(refused);
            when(registry.apply(sync, null)).thenThrow(new DatiException(ErrorCode.DS_SYNC_FAILED, "x".repeat(600)));
            String error = "DS_CONNECTION_FAILED: " + refused.getMessage();

            assertThatThrownBy(() -> proposalService.decide("alice", drafted.getFirst().id(), true, "wrong")).isSameAs(refused);
            assertThatThrownBy(() -> proposalService.decide("alice", drafted.getLast().id(), true, null))
                .isInstanceOf(DatiException.class);

            assertThat(service.read("alice", conversation.id()).turns().getFirst().proposals()).satisfiesExactly(
                first -> {
                    assertThat(first.status()).isEqualTo(AssistantProposalPO.Status.PENDING);
                    assertThat(first.lastError()).isEqualTo(error).doesNotContain("wrong");
                },
                last -> assertThat(last.lastError()).hasSize(AssistantProposalPO.LAST_ERROR_LENGTH));
            var next = service.start("alice", conversation.id(), "Why did it fail?", false, null, null, TIMEOUT);
            assertThat(JsonUtils.parseJson(next.history().getFirst().get("content")).get(0)).isEqualTo(JsonUtils.parseJson(
                JsonUtils.toJson(Map.of("kind", "datasource_create", "target", "MES", "status", "failed", "error", error))));
            service.finish("alice", next, new ChatReply("Re-enter the password", List.of(), true,
                AssistantArtifacts.EMPTY, AssistantTrace.EMPTY));

            when(registry.apply(connect, "right")).thenReturn("ds-new");
            assertThat(proposalService.decide("alice", drafted.getFirst().id(), true, "right").lastError()).isNull();
            assertThat(proposalService.decide("alice", drafted.getLast().id(), false, null).lastError()).isNull();
            assertThat(proposals.findById(drafted.getFirst().id()).orElseThrow().getLastError()).isNull();
            assertThat(proposals.findById(drafted.getLast().id()).orElseThrow().getLastError()).isNull();
        } finally {
            service.delete("alice", conversation.id());
        }
    }

    @Test
    void eachConversationKeepsTheModeItWasCreatedWith() {
        var platform = service.create("alice", AssistantMode.platform);
        var chatConversation = service.create("alice", AssistantMode.chat);
        var started = service.start("alice", platform.id(), "Connect a database", false, null, null, TIMEOUT);
        service.start("alice", chatConversation.id(), "Show yield", false, null, null, TIMEOUT);

        assertThat(started.mode()).isEqualTo(AssistantMode.platform);
        assertThat(service.mode("alice", platform.id())).isEqualTo(AssistantMode.platform);
        assertThat(service.list("alice", AssistantMode.platform, null)).extracting(AssistantConversationService.Conversation::id)
            .containsExactly(platform.id());
        assertThat(service.list("alice", AssistantMode.chat, null)).extracting(AssistantConversationService.Conversation::id)
            .containsExactly(chatConversation.id());
        assertThatThrownBy(() -> service.mode("bob", platform.id())).isInstanceOf(DatiException.class);
    }

    @Test
    void conversationIsOwnedAndASecondTurnReceivesPersistedHistory() {
        var conversation = service.create("alice", AssistantMode.chat);
        var first = service.start("alice", conversation.id(), "Find yield", false, null, null, TIMEOUT);
        var query = new QueryReference("query", "service", "s1", Map.of("metric", "m1", "arguments", Map.of("line", "L1")));
        var artifacts = new AssistantArtifacts(List.of(new Source("metric", "m1", "Yield", "s1"), new Source("metric", "unused", "Unused", "s2")),
            List.of(new QueryResult(List.of("yield"), List.of(List.of(17)), false)), List.of(query));
        when(permissions.canMcpService("service", Permission.VIEW)).thenReturn(true);
        when(permissions.canSubject("s1", Permission.VIEW)).thenReturn(true);
        when(permissions.canSubject("s2", Permission.VIEW)).thenReturn(true);
        assertThat(service.finish("alice", first, new ChatReply("Found yield", List.of(), true, artifacts, AssistantTrace.EMPTY)).turn().artifacts())
            .isEqualTo(artifacts.forClient());
        entityManager.flush();
        entityManager.clear();
        assertThat(service.read("alice", conversation.id()).turns()).singleElement().satisfies(turn -> {
            assertThat(turn.artifacts()).isEqualTo(artifacts.persisted().view());
            assertThat(turn.artifacts().queries().getFirst().arguments()).isEqualTo(Map.of("metric", "m1"));
        });
        assertThat(service.queryReference("alice", conversation.id(), first.turnId(), "query")).isEqualTo(query);
        assertThatThrownBy(() -> service.queryReference("bob", conversation.id(), first.turnId(), "query"))
            .isInstanceOf(DatiException.class);
        service.rename("alice", conversation.id(), "Yield investigation");

        assertThat(service.list("alice", AssistantMode.chat, null)).singleElement().satisfies(item ->
            assertThat(item.title()).isEqualTo("Yield investigation"));
        assertThat(service.list("bob", AssistantMode.chat, null)).isEmpty();
        assertThatThrownBy(() -> service.read("bob", conversation.id())).isInstanceOf(DatiException.class);

        var second = service.start("alice", conversation.id(), "Inspect it", false, null, null, TIMEOUT);
        assertThat(second.history()).extracting(message -> message.get("content"))
            .containsExactly("Find yield", "Found yield", "Inspect it");
    }

    @Test
    void revokedEvidenceAccessHidesPersistedRowsButKeepsQueryReferences() {
        var conversation = service.create("alice", AssistantMode.chat);
        var turn = service.start("alice", conversation.id(), "Find yield", false, null, null, TIMEOUT);
        var query = new QueryReference("query", "service", "s1", Map.of("metric", "m1"));
        var artifacts = new AssistantArtifacts(List.of(new Source("metric", "m1", "Yield", "s1")),
            List.of(new QueryResult(List.of("yield"), List.of(List.of(17)), false)), List.of(query));
        service.finish("alice", turn, new ChatReply("Yield 17", List.of(), true, artifacts,
            new AssistantTrace("Yield 17", List.of(), null)));
        for (boolean serviceVisible : List.of(false, true)) {
            when(permissions.canMcpService("service", Permission.VIEW)).thenReturn(serviceVisible);
            when(permissions.canSubject("s1", Permission.VIEW)).thenReturn(!serviceVisible);
            var hidden = service.read("alice", conversation.id()).turns().getFirst();
            assertThat(hidden.message()).isEqualTo("Find yield");
            assertThat(hidden.reply()).isNotBlank().doesNotContain("17");
            assertThat(hidden.trace()).isEqualTo(AssistantTrace.EMPTY);
            assertThat(hidden.artifacts().sources()).isEmpty();
            assertThat(hidden.artifacts().results()).isEmpty();
            assertThat(hidden.artifacts().queries()).containsExactly(query);
        }
        var follow = service.start("alice", conversation.id(), "Continue", false, null, null, TIMEOUT);
        assertThat(follow.history()).containsExactly(Map.of("role", "user", "content", "Continue"));
        service.fail("alice", follow);
        var retry = service.start("alice", conversation.id(), null, true, follow.turnId(), null, TIMEOUT);
        assertThat(retry.history()).isEqualTo(follow.history());
        when(permissions.canSubject("s1", Permission.VIEW)).thenReturn(true);
        assertThat(service.read("alice", conversation.id()).turns().getFirst().reply()).isEqualTo("Yield 17");
    }

    @Test
    void revokedContextHidesAnAnswerWithoutResultRows() {
        var session = service.create("alice", AssistantMode.chat).id();
        var context = new AssistantPageContext(null, "service", null, null, null);
        var first = service.start("alice", session, "Find yield", false, null, context, TIMEOUT);
        service.finish("alice", first, new ChatReply("Yield 17", List.of(), true, AssistantArtifacts.EMPTY, AssistantTrace.EMPTY));
        assertThat(service.read("alice", session).turns().getFirst().reply()).doesNotContain("17");
        assertThat(service.start("alice", session, "Continue", false, null, null, TIMEOUT).history())
            .containsExactly(Map.of("role", "user", "content", "Continue"));
    }

    @Test
    void readsStoredArtifactsCreatedWithoutAReadScope() {
        var artifacts = JsonUtils.fromJson("""
            {"sources":[],"results":[],"queries":[]}
            """, AssistantArtifacts.Persisted.class);

        assertThat(artifacts.readScope()).isEqualTo(AssistantArtifacts.ReadScope.EMPTY);
        assertThat(artifacts.view()).isEqualTo(AssistantArtifacts.EMPTY);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void revokedAccessAlsoHidesAnswersBasedOnPriorTurns(boolean revokeService) {
        when(permissions.canMcpService("service", Permission.VIEW)).thenReturn(true);
        when(permissions.canSubject("quality", Permission.VIEW)).thenReturn(true);
        var session = service.create("alice", AssistantMode.chat).id();
        var context = new AssistantPageContext("quality", "service", null, null, null);
        var first = service.start("alice", session, "What does this metric mean?", false, null, context, TIMEOUT);
        var artifacts = new AssistantArtifacts(List.of(new Source("term", "term-1", "Yield", "quality")),
            List.of(), List.of());
        service.finish("alice", first, new ChatReply("Restricted definition", List.of(), true, artifacts, AssistantTrace.EMPTY));

        var second = service.start("alice", session, "Summarize", false, null, null, TIMEOUT);
        assertThat(second.history()).extracting(message -> message.get("content")).contains("Restricted definition");
        service.finish("alice", second, new ChatReply("Restricted summary", List.of(), true, AssistantArtifacts.EMPTY,
            AssistantTrace.EMPTY));
        entityManager.flush();
        entityManager.clear();
        assertThat(service.read("alice", session).turns().getLast().reply()).isEqualTo("Restricted summary");

        if (revokeService) {
            when(permissions.canMcpService("service", Permission.VIEW)).thenReturn(false);
        } else {
            when(permissions.canSubject("quality", Permission.VIEW)).thenReturn(false);
        }
        assertThat(service.read("alice", session).turns()).allSatisfy(turn ->
            assertThat(turn.reply()).isNotBlank().doesNotContain("Restricted"));
        assertThat(service.start("alice", session, "Continue", false, null, null, TIMEOUT).history())
            .containsExactly(Map.of("role", "user", "content", "Continue"));
    }

    @Test
    void editingEarlierTurnReusesContextAndTruncatesMessagesAndUnappliedProposals() {
        var session = service.create("alice", AssistantMode.chat).id();
        var context = new AssistantPageContext(null, "mcp-original", null, null, null);
        var first = service.start("alice", session, "Find yield", false, null, context, TIMEOUT);
        var draft = new Proposal("metric", "m1", "Yield", "description", "old", "new", "test", "v1");
        var firstResult = service.finish("alice", first, new ChatReply("Original", List.of(draft), true, AssistantArtifacts.EMPTY, AssistantTrace.EMPTY));
        var pending = firstResult.turn().proposals().getFirst().id();
        service.setFeedback("alice", firstResult.turn().replyId(), Feedback.UP);
        var second = service.start("alice", session, "Follow-up", false, null, null, TIMEOUT);
        var secondResult = service.finish("alice", second, new ChatReply("Follow-up answer", List.of(draft, draft), true, AssistantArtifacts.EMPTY, AssistantTrace.EMPTY));
        var applied = secondResult.turn().proposals().getFirst().id();
        var removed = secondResult.turn().proposals().getLast().id();
        proposalService.decide("alice", applied, true, null);
        entityManager.flush();
        entityManager.clear();

        var edit = service.start("alice", session, "Find weekly yield", false, first.turnId(),
            new AssistantPageContext("ignored", null, null, null, null), TIMEOUT);
        assertThat(edit.turnId()).isEqualTo(first.turnId());
        assertThat(edit.context()).isEqualTo(context);
        assertThat(edit.history()).containsExactly(
            Map.of("role", "system", "content", "[{\"kind\":\"metric\",\"target\":\"Yield\",\"status\":\"applied\"}]"),
            Map.of("role", "user", "content", "Find weekly yield"));
        entityManager.flush();
        entityManager.clear();
        assertThat(service.read("alice", session).turns()).singleElement().satisfies(turn -> {
            assertThat(turn.status()).isEqualTo(AssistantConversationService.Status.RUNNING);
            assertThat(turn.replyId()).isNull();
            assertThat(turn.proposals()).isEmpty();
        });
        assertThat(proposals.findById(pending).orElseThrow().getStatus().name()).isEqualTo("SUPERSEDED");
        assertThat(proposals.findById(removed)).isEmpty();
        assertThat(proposals.findById(applied)).isPresent();
        assertThatThrownBy(() -> service.setFeedback("alice", firstResult.turn().replyId(), Feedback.UP))
            .isInstanceOf(DatiException.class);
        service.fail("alice", edit);
        var retry = service.start("alice", session, null, true, first.turnId(), null, TIMEOUT);
        assertThat(retry.history()).isEqualTo(edit.history());
        assertThat(retry.context()).isEqualTo(context);
        service.fail("alice", edit);
        var replacement = service.finish("alice", retry, new ChatReply("Replacement", List.of(), true, AssistantArtifacts.EMPTY, AssistantTrace.EMPTY));
        assertThat(replacement.turn().replyId()).isNotEqualTo(firstResult.turn().replyId());
        assertThat(replacement.turn().feedback()).isNull();
    }

    @Test
    void rejectsForeignAndUnknownTurnIdsAndStoresOwnerFeedbackWithTheReply() {
        var session = service.create("alice", AssistantMode.chat).id();
        var otherSession = service.create("alice", AssistantMode.chat).id();
        var turn = service.start("alice", session, "Find yield", false, null, null, TIMEOUT);
        var trace = new AssistantTrace("Checking the catalog", List.of(), null);
        var result = service.finish("alice", turn, new ChatReply("Found it", List.of(), true, AssistantArtifacts.EMPTY, trace));
        var reply = result.turn().replyId();
        assertThat(result.turn().trace()).isEqualTo(trace);
        assertNotFound(() -> service.start("alice", otherSession, null, true, turn.turnId(), null, TIMEOUT));
        assertNotFound(() -> service.start("bob", session, null, true, turn.turnId(), null, TIMEOUT));
        assertNotFound(() -> service.start("alice", session, null, true, "missing", null, TIMEOUT));
        assertNotFound(() -> service.setFeedback("bob", reply, Feedback.UP));
        assertNotFound(() -> service.setFeedback("alice", turn.turnId(), Feedback.UP));

        service.setFeedback("alice", reply, Feedback.DOWN);
        entityManager.flush();
        entityManager.clear();
        assertThat(service.read("alice", session).turns()).singleElement().satisfies(saved -> {
            assertThat(saved.replyId()).isEqualTo(reply);
            assertThat(saved.feedback()).isEqualTo(Feedback.DOWN);
            assertThat(saved.trace()).isEqualTo(trace);
        });
        service.setFeedback("alice", reply, null);
        assertThat(service.read("alice", session).turns().getFirst().feedback()).isNull();
    }

    private void assertNotFound(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(DatiException.class,
            ex -> assertThat(ex.getCode()).isEqualTo(ErrorCode.NOT_FOUND));
    }

    @Test
    void searchesNonEmptyOwnedSessionsByLiteralTitleIgnoringCase() {
        var session = service.create("alice", AssistantMode.chat).id();
        var foreign = service.create("bob", AssistantMode.chat).id();
        service.create("alice", AssistantMode.chat);
        service.start("alice", session, "Q4 Yield_Review", false, null, null, TIMEOUT);
        service.start("bob", foreign, "Q4 Yield_Review", false, null, null, TIMEOUT);
        assertThat(service.list("alice", AssistantMode.chat, "yIeLd_")).extracting(AssistantConversationService.Conversation::id)
            .containsExactly(session);
        assertThat(service.list("alice", AssistantMode.chat, "Yield%")).isEmpty();
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void concurrentStartsAllowExactlyOneCommittedTurnAndBlockAnEditUntilItEnds() throws Exception {
        var session = service.create("alice", AssistantMode.chat).id();
        var first = service.start("alice", session, "Earlier", false, null, null, TIMEOUT);
        service.finish("alice", first, new ChatReply("Earlier answer", List.of(), true, AssistantArtifacts.EMPTY, AssistantTrace.EMPTY));
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            java.util.concurrent.Callable<Object> submit = () -> {
                barrier.await(10, TimeUnit.SECONDS);
                try {
                    return service.start("alice", session, "Follow-up", false, null, null, TIMEOUT);
                } catch (DatiException e) {
                    return e.getCode();
                }
            };
            var a = pool.submit(submit);
            var b = pool.submit(submit);
            var outcomes = List.of(a.get(15, TimeUnit.SECONDS), b.get(15, TimeUnit.SECONDS));
            assertThat(outcomes).contains(ErrorCode.SM_ASSISTANT_CONFLICT);
            var winner = outcomes.stream().filter(AssistantConversationService.StartedTurn.class::isInstance)
                .map(AssistantConversationService.StartedTurn.class::cast).findFirst().orElseThrow();
            try {
                assertThat(service.read("alice", session).turns()).hasSize(2);
                assertThatThrownBy(() -> service.start("alice", session, "Edit", false, first.turnId(), null, TIMEOUT))
                    .isInstanceOfSatisfying(DatiException.class,
                        ex -> assertThat(ex.getCode()).isEqualTo(ErrorCode.SM_ASSISTANT_CONFLICT));
            } finally {
                service.fail("alice", winner);
            }
        } finally {
            service.delete("alice", session);
        }
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void cancellationClearsTheCommittedAttemptWithoutAStreamAndIgnoresStaleWorkerCleanup() throws Exception {
        var session = service.create("alice", AssistantMode.chat).id();
        var first = service.start("alice", session, "Find yield", false, null, null, TIMEOUT);
        try {
            assertThat(service.cancelActive("bob", session, first.attemptId())).isNull();
            assertThat(service.isActive("alice", first)).isTrue();
            assertThat(service.cancelActive("alice", session, first.attemptId())).isEqualTo(first.attemptId());
            assertThat(service.isActive("alice", first)).isFalse();
            assertThat(service.read("alice", session).turns().getFirst().status())
                .isEqualTo(AssistantConversationService.Status.FAILED);
            var racing = service.start("alice", session, null, true, null, null, TIMEOUT);
            var barrier = new CyclicBarrier(2);
            try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
                var workerFinally = pool.submit(() -> {
                    barrier.await(5, TimeUnit.SECONDS);
                    service.fail("alice", racing);
                    return null;
                });
                var cancelEndpoint = pool.submit(() -> {
                    barrier.await(5, TimeUnit.SECONDS);
                    return service.cancelActive("alice", session, racing.attemptId());
                });
                String canceled = cancelEndpoint.get(10, TimeUnit.SECONDS);
                assertThat(canceled == null || canceled.equals(racing.attemptId())).isTrue();
                var next = service.start("alice", session, null, true, null, null, TIMEOUT);
                workerFinally.get(10, TimeUnit.SECONDS);
                service.fail("alice", racing);
                assertThat(service.cancelActive("alice", session, racing.attemptId())).isNull();
                assertThat(service.isActive("alice", next)).isTrue();
            }
        } finally {
            service.cancelActive("alice", session, null);
            service.delete("alice", session);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"implicit-last", "explicit-last", "explicit-earlier"})
    void retryKeepsTheAnswerFeedbackAndProposalUntilASuccessfulReplacement(String scenario) {
        var session = service.create("alice", AssistantMode.chat).id();
        var first = service.start("alice", session, "Find yield", false, null, null, TIMEOUT);
        var draft = new Proposal("metric", "m1", "Yield", "description", "old", "new", "test", "v1");
        var original = service.finish("alice", first,
            new ChatReply("Original answer", List.of(draft), true, AssistantArtifacts.EMPTY, AssistantTrace.EMPTY)).turn();
        service.setFeedback("alice", original.replyId(), Feedback.UP);

        if ("explicit-earlier".equals(scenario)) {
            var later = service.start("alice", session, "Next question", false, null, null, TIMEOUT);
            service.finish("alice", later,
                new ChatReply("Later reply", List.of(), true, AssistantArtifacts.EMPTY, AssistantTrace.EMPTY));
        }
        String turnId = "implicit-last".equals(scenario) ? null : first.turnId();
        var retry = service.start("alice", session, null, true, turnId, null, TIMEOUT);
        assertThat(service.read("alice", session).turns()).singleElement().satisfies(turn -> {
            assertThat(turn.status()).isEqualTo(AssistantConversationService.Status.RUNNING);
            assertThat(turn.replyId()).isEqualTo(original.replyId());
            assertThat(turn.proposals()).isEqualTo(original.proposals());
        });
        service.cancelActive("alice", session, null);
        assertThat(service.read("alice", session).turns().getFirst())
            .isEqualTo(new AssistantConversationService.Turn(first.turnId(), "Find yield", original.reply(),
                AssistantConversationService.Status.SUCCEEDED, original.proposals(), AssistantArtifacts.EMPTY,
                original.replyId(), Feedback.UP, AssistantTrace.EMPTY));

        var unavailable = service.start("alice", session, null, true, turnId, null, TIMEOUT);
        assertThat(service.finish("alice", unavailable,
            new ChatReply(null, List.of(), false, AssistantArtifacts.EMPTY, AssistantTrace.EMPTY)).turn().replyId())
            .isEqualTo(original.replyId());
        var succeeds = service.start("alice", session, null, true, turnId, null, TIMEOUT);
        var replacement = service.finish("alice", succeeds,
            new ChatReply("Replacement", List.of(), true, AssistantArtifacts.EMPTY, AssistantTrace.EMPTY)).turn();
        assertThat(replacement.reply()).isEqualTo("Replacement");
        assertThat(replacement.replyId()).isNotEqualTo(original.replyId());
        assertThat(replacement.proposals()).isEmpty();
        entityManager.flush();
        entityManager.clear();
        assertThat(proposals.findById(original.proposals().getFirst().id()).orElseThrow().getStatus().name())
            .isEqualTo("SUPERSEDED");
    }

    @Test
    void retryReusesTheLastPromptWithoutAddingADuplicateTurn() {
        var conversation = service.create("alice", AssistantMode.chat);
        var first = service.start("alice", conversation.id(), "Find yield", false, null, null, TIMEOUT);
        service.fail("alice", first);

        var retry = service.start("alice", conversation.id(), null, true, null, null, TIMEOUT);
        assertThat(retry.turnId()).isEqualTo(first.turnId());
        service.finish("alice", retry, new ChatReply("Found it", List.of(), true, AssistantArtifacts.EMPTY, AssistantTrace.EMPTY));
        assertThat(service.read("alice", conversation.id()).turns()).hasSize(1);
        service.delete("alice", conversation.id());
        assertThat(service.list("alice", AssistantMode.chat, null)).isEmpty();
    }
}
