package com.dati.semantic.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.JsonUtils;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.model.Concept;
import com.dati.semantic.repository.dao.ConceptDAO;
import com.dati.semantic.repository.dao.ConceptRelationDAO;
import com.dati.semantic.repository.po.ConceptRelationPO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OntologyAssistantProposalsTest {
    @Mock ConceptDAO concepts;
    @Mock ConceptRelationDAO relations;
    @Mock PermissionService permissions;
    @Mock OntologyService ontology;
    @InjectMocks OntologyAssistantProposals proposals;

    private AssistantProposalRegistry registry;

    @BeforeEach
    void setUp() {
        registry = new AssistantProposalRegistry(List.of(proposals));
    }

    @Test
    void confirmsConceptCreationOnlyAfterRecheckingEditPermission() {
        var payload = JsonUtils.parseJson("""
            {"code":"station","name":"Station","definition":"Production station",
             "table_id":"stations","primary_key_column":"station_id"}
            """);
        var proposal = registry.propose("concept_create", "subject", payload, "Catalog");
        verifyNoInteractions(ontology);
        assertThat(JsonUtils.parseJson(proposal.proposedValue()).path("table_id").asText()).isEqualTo("stations");
        when(ontology.createConcept(eq("subject"), any())).thenReturn(new Concept("concept-new", "subject", "station",
            "Station", "Production station", List.of(), "stations", "station_id", null, null, null));

        assertThat(registry.apply(proposal, null)).isEqualTo("concept-new");
        verify(ontology).createConcept(eq("subject"), argThat(model -> model.code().equals("station")));
    }

    @Test
    void rejectsConfirmationWhenEditPermissionWasRevoked() {
        var payload = JsonUtils.parseJson("""
            {"code":"station","name":"Station","definition":"Production station",
             "table_id":"stations","primary_key_column":"station_id"}
            """);
        var proposal = registry.propose("concept_create", "subject", payload, "Catalog");
        doThrow(new DatiException(ErrorCode.PERMISSION_DENIED)).when(permissions)
            .requireSubject("subject", Permission.EDIT);

        assertThatThrownBy(() -> registry.apply(proposal, null))
            .isInstanceOfSatisfying(DatiException.class,
                error -> assertThat(error.getCode()).isEqualTo(ErrorCode.PERMISSION_DENIED));
        verifyNoInteractions(ontology);
    }

    @Test
    void rejectsDeletingARelationThatChangedAfterReview() {
        var relation = new ConceptRelationPO();
        relation.setId("link");
        relation.setSubjectId("subject");
        relation.setName("Runs at");
        relation.setUpdatedAt(Instant.EPOCH);
        when(relations.findById("link")).thenReturn(Optional.of(relation));
        var proposal = registry.propose("concept_relation_delete", "link", JsonUtils.parseJson("{}"), "Catalog");
        relation.setUpdatedAt(Instant.EPOCH.plusSeconds(1));

        assertThatThrownBy(() -> registry.apply(proposal, null))
            .isInstanceOfSatisfying(DatiException.class,
                error -> assertThat(error.getCode()).isEqualTo(ErrorCode.SM_ASSISTANT_CONFLICT));
        verifyNoInteractions(ontology);
    }
}
