package com.dati.semantic.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.JsonUtils;
import com.dati.semantic.domain.model.AssistantSecret;
import com.dati.semantic.domain.service.AssistantChatService.Proposal;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("AssistantProposalRegistry tests")
class AssistantProposalRegistryTest {

    /** Stores one note whose version and text the test can change between draft and confirmation. */
    private static final class Notes implements AssistantProposalHandler {
        String version = "v1";
        String text = "old";
        final List<String> applied = new ArrayList<>();

        @Override
        public Set<String> kinds() {
            return Set.of("note_update", "note_create");
        }

        @Override
        public String describe(String kind) {
            return "doc of " + kind;
        }

        @Override
        public Proposal propose(String kind, String targetId, JsonNode payload, String reason) {
            return new Proposal(kind, targetId, "Note", "text", kind.endsWith("_create") ? "" : text,
                payload.path("text").asText(), reason, kind.endsWith("_create") ? "new" : version);
        }

        @Override
        public Current current(Proposal proposal) {
            return proposal.kind().endsWith("_create") ? null : new Current(version, text);
        }

        @Override
        public String apply(Proposal proposal, String secret) {
            applied.add(proposal.proposedValue() + "/" + secret);
            return proposal.kind().endsWith("_create") ? "note-2" : null;
        }

        @Override
        public AssistantSecret secret(String kind) {
            return "note_create".equals(kind) ? AssistantSecret.api_key : null;
        }
    }

    private final Notes notes = new Notes();
    private final AssistantProposalRegistry registry = new AssistantProposalRegistry(List.of(notes));

    private Proposal draft(String kind) {
        return registry.propose(kind, "note-1", JsonUtils.parseJson("{\"text\":\"new\"}"), "r");
    }

    @Test
    @DisplayName("kinds are listed sorted, each documented by its handler")
    void listsAndDescribesEveryKind() {
        assertThat(registry.kinds()).containsExactly("note_create", "note_update");
        assertThat(registry.describe("note_update")).isEqualTo("doc of note_update");
        assertThatThrownBy(() -> registry.describe("note_delete")).isInstanceOfSatisfying(DatiException.class,
            error -> assertThat(error.getCode()).isEqualTo(ErrorCode.SM_ASSISTANT_INVALID_DRAFT));
        assertThat(registry.secret("note_create")).isEqualTo(AssistantSecret.api_key);
        assertThat(registry.secret("note_update")).isNull();
    }

    @Test
    @DisplayName("two handlers claiming the same kind fail at startup")
    void duplicateKindFailsFast() {
        assertThatThrownBy(() -> new AssistantProposalRegistry(List.of(notes, new Notes())))
            .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("an unknown kind is an invalid draft")
    void unknownKindIsInvalid() {
        assertThatThrownBy(() -> draft("note_delete")).isInstanceOfSatisfying(DatiException.class,
            error -> assertThat(error.getCode()).isEqualTo(ErrorCode.SM_ASSISTANT_INVALID_DRAFT));
    }

    @Test
    @DisplayName("a confirmed change is applied only while the target still matches the draft")
    void appliesOnlyAnUnchangedTarget() {
        var update = draft("note_update");
        notes.version = "v2";
        assertConflict(update);
        notes.version = "v1";
        notes.text = "edited elsewhere";
        assertConflict(update);
        assertThat(notes.applied).isEmpty();

        notes.text = "old";
        assertThat(registry.apply(update, null)).isNull();
        assertThat(notes.applied).containsExactly("new/null");
    }

    @Test
    @DisplayName("a create returns the new id and receives the confirmation secret")
    void createReturnsTheNewId() {
        assertThat(registry.apply(draft("note_create"), "typed-key")).isEqualTo("note-2");
        assertThat(notes.applied).containsExactly("new/typed-key");
    }

    private void assertConflict(Proposal proposal) {
        assertThatThrownBy(() -> registry.apply(proposal, null)).isInstanceOfSatisfying(DatiException.class,
            error -> assertThat(error.getCode()).isEqualTo(ErrorCode.SM_ASSISTANT_CONFLICT));
    }
}
