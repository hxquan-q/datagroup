package com.dati.semantic.domain.service;

import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.JsonUtils;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.model.Concept;
import com.dati.semantic.domain.model.ConceptRelation;
import com.dati.semantic.domain.service.AssistantChatService.Proposal;
import com.dati.semantic.repository.dao.ConceptDAO;
import com.dati.semantic.repository.dao.ConceptRelationDAO;
import com.dati.semantic.repository.mapper.OntologyMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class OntologyAssistantProposals implements AssistantProposalHandler {
    private static final String CONCEPT_PAYLOAD =
        "payload={code,name,definition,synonyms,table_id,primary_key_column,display_column}";
    private static final String RELATION_PAYLOAD =
        "payload={from_concept_id,to_concept_id,name,cardinality,definition,table_relation_id}";
    private static final Map<String, String> DOCS = Map.of(
        "concept_create", "target_id=subject_id, " + CONCEPT_PAYLOAD,
        "concept_update", "target_id=concept_id, " + CONCEPT_PAYLOAD,
        "concept_delete", "target_id=concept_id",
        "concept_relation_create", "target_id=subject_id, " + RELATION_PAYLOAD,
        "concept_relation_update", "target_id=concept_relation_id, " + RELATION_PAYLOAD,
        "concept_relation_delete", "target_id=concept_relation_id");

    private final ConceptDAO concepts;
    private final ConceptRelationDAO relations;
    private final OntologyService ontology;
    private final PermissionService permissions;

    private record Target(String subjectId, String name, String version, String value) {}

    @Override
    public Set<String> kinds() {
        return DOCS.keySet();
    }

    @Override
    public String describe(String kind) {
        return DOCS.get(kind);
    }

    @Override
    @Transactional(readOnly = true)
    public Proposal propose(String kind, String target, JsonNode payload, String reason) {
        boolean create = kind.endsWith("_create");
        boolean delete = kind.endsWith("_delete");
        boolean relation = kind.startsWith("concept_relation_");
        Target current = create ? null : target(target, relation);
        String subject = create ? target : current.subjectId();
        if (subject.isBlank()) throw invalid("subject_id is required");
        permissions.requireSubject(subject, Permission.EDIT);
        String proposed = delete ? "DELETE" : JsonUtils.toJson(relation ? relation(payload, create) : concept(payload, create));
        return new Proposal(kind, target, create ? text(payload, "name", 64) : current.name(),
            create ? "create" : delete ? "delete" : "update",
            create ? "" : current.value(), proposed, reason, create ? "new" : current.version());
    }

    @Override
    public Current current(Proposal proposal) {
        if (proposal.kind().endsWith("_create")) return null;
        Target target = target(proposal.targetId(), proposal.kind().startsWith("concept_relation_"));
        return new Current(target.version(), target.value());
    }

    @Override
    @Transactional
    public String apply(Proposal proposal, String secret) {
        boolean create = proposal.kind().endsWith("_create");
        boolean delete = proposal.kind().endsWith("_delete");
        boolean relation = proposal.kind().startsWith("concept_relation_");
        String id = proposal.targetId();
        String subject = create ? id : target(id, relation).subjectId();
        permissions.requireSubject(subject, Permission.EDIT);
        if (delete) {
            if (relation) ontology.deleteRelation(subject, id);
            else ontology.deleteConcept(subject, id);
            return null;
        }
        JsonNode payload = JsonUtils.parseJson(proposal.proposedValue());
        if (relation) {
            var model = relation(payload, create);
            if (create) return ontology.createRelation(subject, model).id();
            ontology.updateRelation(subject, id, model);
        } else {
            var model = concept(payload, create);
            if (create) return ontology.createConcept(subject, model).id();
            ontology.updateConcept(subject, id, model);
        }
        return null;
    }

    private Target target(String target, boolean relation) {
        if (relation) {
            var po = relations.findById(target)
                .orElseThrow(() -> new DatiException(ErrorCode.SM_CONCEPT_RELATION_NOT_FOUND, target));
            permissions.requireSubject(po.getSubjectId(), Permission.EDIT);
            return new Target(po.getSubjectId(), po.getName(), Objects.toString(po.getUpdatedAt()),
                JsonUtils.toJson(OntologyMapper.toRelation(po)));
        }
        var po = concepts.findById(target)
            .orElseThrow(() -> new DatiException(ErrorCode.SM_CONCEPT_NOT_FOUND, target));
        permissions.requireSubject(po.getSubjectId(), Permission.EDIT);
        return new Target(po.getSubjectId(), po.getName(), Objects.toString(po.getUpdatedAt()),
            JsonUtils.toJson(OntologyMapper.toConcept(po)));
    }

    private static Concept concept(JsonNode payload, boolean create) {
        String code = text(payload, "code", 128);
        if (!code.matches("[a-z][a-z0-9_]*")) throw invalid("invalid concept code");
        List<String> synonyms = new ArrayList<>();
        var values = payload.path("synonyms");
        if (!values.isMissingNode() && !values.isNull() && (!values.isArray() || values.size() > 100)) {
            throw invalid("invalid concept synonyms");
        }
        for (JsonNode item : values) {
            if (!item.isTextual() || item.asText().isBlank() || item.asText().length() > 128) throw invalid("invalid synonym");
            synonyms.add(item.asText());
        }
        var display = payload.path("display_column");
        if (!display.isMissingNode() && !display.isNull() && (!display.isTextual() || display.asText().length() > 128)) {
            throw invalid("invalid display_column");
        }
        String actor = RequestContext.currentUserId();
        return new Concept(null, null, code, text(payload, "name", 64), text(payload, "definition", 1024),
            synonyms, text(payload, "table_id", 64), text(payload, "primary_key_column", 128),
            display.asText(null), create ? actor : null, actor);
    }

    private static ConceptRelation relation(JsonNode payload, boolean create) {
        ConceptRelation.Cardinality cardinality;
        try {
            cardinality = ConceptRelation.Cardinality.valueOf(text(payload, "cardinality", 32));
        } catch (IllegalArgumentException error) {
            throw invalid("invalid cardinality");
        }
        String actor = RequestContext.currentUserId();
        return new ConceptRelation(null, null, text(payload, "from_concept_id", 36), text(payload, "to_concept_id", 36),
            text(payload, "name", 64), cardinality, text(payload, "definition", 1024), text(payload, "table_relation_id", 36),
            create ? actor : null, actor);
    }

    private static String text(JsonNode payload, String field, int max) {
        var value = payload.path(field);
        if (!value.isTextual() || value.asText().isBlank() || value.asText().length() > max) throw invalid("invalid " + field);
        return value.asText();
    }

    private static DatiException invalid(String message) {
        return new DatiException(ErrorCode.SM_ASSISTANT_INVALID_DRAFT, message);
    }
}
