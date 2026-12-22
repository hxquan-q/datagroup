package com.dati.semantic.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.HashUtils;
import com.dati.common.JsonUtils;
import com.dati.datasource.repository.dao.ColumnInfoDAO;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.model.Concept;
import com.dati.semantic.domain.model.ConceptRelation;
import com.dati.semantic.repository.dao.ConceptDAO;
import com.dati.semantic.repository.dao.ConceptRelationDAO;
import com.dati.semantic.repository.dao.SubjectTableDAO;
import com.dati.semantic.repository.dao.TableRelationDAO;
import com.dati.semantic.repository.mapper.OntologyMapper;
import com.dati.semantic.repository.po.ConceptPO;
import com.dati.semantic.repository.po.ConceptRelationPO;
import lombok.RequiredArgsConstructor;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
public class OntologyService {
    private static final Pattern CONCEPT_CODE_CONSTRAINT = Pattern.compile(
        "(?:[^.]+\\.)*uk_semantic_concept_subject_code(?:_index_\\d+)?", Pattern.CASE_INSENSITIVE);
    private final ConceptDAO concepts;
    private final ConceptRelationDAO relations;
    private final SubjectTableDAO subjectTables;
    private final TableRelationDAO tableRelations;
    private final ColumnInfoDAO columns;
    private final PermissionService permissions;
    private SemanticRevisionRegistry revisionRegistry;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setRevisionRegistry(SemanticRevisionRegistry revisionRegistry) {
        this.revisionRegistry = revisionRegistry;
    }

    @Transactional(readOnly = true)
    public Page<Concept> listConcepts(String subjectId, Pageable pageable) {
        permissions.requireSubject(subjectId, Permission.VIEW);
        return concepts.findBySubjectId(subjectId, pageable).map(OntologyMapper::toConcept);
    }

    @Transactional(readOnly = true)
    public Concept getConcept(String subjectId, String id) {
        permissions.requireSubject(subjectId, Permission.VIEW);
        return OntologyMapper.toConcept(requireConcept(subjectId, id));
    }

    @Transactional
    public Concept createConcept(String subjectId, Concept concept) {
        permissions.requireSubject(subjectId, Permission.EDIT);
        var po = new ConceptPO();
        po.setSubjectId(subjectId);
        return saveConcept(po, concept);
    }

    @Transactional
    public Concept updateConcept(String subjectId, String id, Concept concept) {
        permissions.requireSubject(subjectId, Permission.EDIT);
        return saveConcept(requireConcept(subjectId, id), concept);
    }

    @Transactional
    public void deleteConcept(String subjectId, String id) {
        permissions.requireSubject(subjectId, Permission.EDIT);
        concepts.delete(requireConcept(subjectId, id));
    }

    @Transactional(readOnly = true)
    public Page<ConceptRelation> listRelations(String subjectId, Pageable pageable) {
        permissions.requireSubject(subjectId, Permission.VIEW);
        return relations.findBySubjectId(subjectId, pageable).map(OntologyMapper::toRelation);
    }

    @Transactional(readOnly = true)
    public ConceptRelation getRelation(String subjectId, String id) {
        permissions.requireSubject(subjectId, Permission.VIEW);
        return OntologyMapper.toRelation(requireRelation(subjectId, id));
    }

    @Transactional
    public ConceptRelation createRelation(String subjectId, ConceptRelation relation) {
        permissions.requireSubject(subjectId, Permission.EDIT);
        var po = new ConceptRelationPO();
        po.setSubjectId(subjectId);
        return saveRelation(po, relation);
    }

    @Transactional
    public ConceptRelation updateRelation(String subjectId, String id, ConceptRelation relation) {
        permissions.requireSubject(subjectId, Permission.EDIT);
        return saveRelation(requireRelation(subjectId, id), relation);
    }

    @Transactional
    public void deleteRelation(String subjectId, String id) {
        permissions.requireSubject(subjectId, Permission.EDIT);
        relations.delete(requireRelation(subjectId, id));
    }

    private Concept saveConcept(ConceptPO po, Concept concept) {
        String subjectId = po.getSubjectId();
        concepts.findBySubjectIdAndCode(subjectId, concept.code())
            .filter(existing -> !existing.getId().equals(po.getId()))
            .ifPresent(existing -> { throw new DatiException(ErrorCode.SM_CONCEPT_CODE_EXISTS, concept.code()); });
        var subjectTable = subjectTables.findBySubjectIdAndTableId(subjectId, concept.tableId())
            .orElseThrow(() -> new DatiException(ErrorCode.SM_TABLE_NOT_IN_SUBJECT, concept.tableId(), subjectId));
        if (po.getSubjectTable() != null
            && !concept.tableId().equals(po.getSubjectTable().getTableId())
            && relations.existsByFromConceptIdOrToConceptId(po.getId(), po.getId())) {
            throw new DatiException(ErrorCode.SM_CONCEPT_TABLE_IN_USE);
        }
        requireColumn(concept.tableId(), concept.primaryKeyColumn());
        if (concept.displayColumn() != null) {
            requireColumn(concept.tableId(), concept.displayColumn());
        }
        String beforeRef = po.getId() == null ? "0" : conceptFingerprint(po);
        OntologyMapper.applyConcept(po, concept, subjectTable);
        try {
            ConceptPO saved = concepts.saveAndFlush(po);
            if (revisionRegistry != null) {
                revisionRegistry.record(SemanticRevisionRegistry.ObjectType.CONCEPT, saved.getId(),
                        null, subjectId, beforeRef, conceptFingerprint(saved),
                        SemanticRevisionRegistry.IndexSyncStatus.NOT_APPLICABLE);
            }
            return OntologyMapper.toConcept(saved);
        } catch (DataIntegrityViolationException error) {
            for (Throwable cause = error.getCause(); cause != null; cause = cause.getCause()) {
                if (cause instanceof ConstraintViolationException violation
                    && violation.getConstraintName() != null
                    && CONCEPT_CODE_CONSTRAINT.matcher(violation.getConstraintName()).matches()) {
                    throw new DatiException(ErrorCode.SM_CONCEPT_CODE_EXISTS, concept.code());
                }
            }
            throw error;
        }
    }

    private ConceptRelation saveRelation(ConceptRelationPO po, ConceptRelation relation) {
        String subjectId = po.getSubjectId();
        String from = requireConcept(subjectId, relation.fromConceptId()).getSubjectTable().getTableId();
        String to = requireConcept(subjectId, relation.toConceptId()).getSubjectTable().getTableId();
        tableRelations.findById(relation.tableRelationId())
            .filter(join -> subjectId.equals(join.getSubjectId()))
            .filter(join -> (from.equals(join.getFactTableId()) && to.equals(join.getDimensionTableId()))
                || (to.equals(join.getFactTableId()) && from.equals(join.getDimensionTableId())))
            .orElseThrow(() -> new DatiException(ErrorCode.SM_CONCEPT_RELATION_INVALID));
        String beforeRef = po.getId() == null ? "0" : conceptRelationFingerprint(po);
        OntologyMapper.applyRelation(po, relation);
        ConceptRelationPO saved = relations.saveAndFlush(po);
        if (revisionRegistry != null) {
            revisionRegistry.record(SemanticRevisionRegistry.ObjectType.CONCEPT_RELATION, saved.getId(),
                    null, subjectId, beforeRef, conceptRelationFingerprint(saved),
                    SemanticRevisionRegistry.IndexSyncStatus.NOT_APPLICABLE);
        }
        return OntologyMapper.toRelation(saved);
    }

    public static String conceptFingerprint(ConceptPO po) {
        return conceptFingerprint(
                po.getId(),
                po.getSubjectId(),
                po.getCode(),
                po.getName(),
                po.getDescription(),
                po.getSynonyms(),
                po.getSubjectTable() == null ? "" : po.getSubjectTable().getTableId(),
                po.getPrimaryKeyColumn(),
                po.getDisplayColumn());
    }

    public static String conceptFingerprint(String id, String subjectId, String code, String name,
                                            String definition, List<String> synonyms, String tableId,
                                            String primaryKeyColumn, String displayColumn) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("id", Objects.requireNonNullElse(id, ""));
        payload.put("subject_id", Objects.requireNonNullElse(subjectId, ""));
        payload.put("code", Objects.requireNonNullElse(code, ""));
        payload.put("name", Objects.requireNonNullElse(name, ""));
        payload.put("definition", Objects.requireNonNullElse(definition, ""));
        payload.put("synonyms", synonyms == null ? List.of()
                : synonyms.stream().filter(Objects::nonNull).sorted().toList());
        payload.put("table_id", Objects.requireNonNullElse(tableId, ""));
        payload.put("primary_key_column", Objects.requireNonNullElse(primaryKeyColumn, ""));
        payload.put("display_column", Objects.requireNonNullElse(displayColumn, ""));
        return HashUtils.sha256Hex(JsonUtils.toJson(payload));
    }

    public static String conceptRelationFingerprint(ConceptRelationPO po) {
        return conceptRelationFingerprint(
                po.getId(),
                po.getSubjectId(),
                po.getFromConceptId(),
                po.getToConceptId(),
                po.getName(),
                po.getCardinality() == null ? "" : po.getCardinality().name(),
                po.getDescription(),
                po.getTableRelationId());
    }

    public static String conceptRelationFingerprint(String id, String subjectId, String fromConceptId,
                                                    String toConceptId, String name, String cardinality,
                                                    String definition, String tableRelationId) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("id", Objects.requireNonNullElse(id, ""));
        payload.put("subject_id", Objects.requireNonNullElse(subjectId, ""));
        payload.put("from_concept_id", Objects.requireNonNullElse(fromConceptId, ""));
        payload.put("to_concept_id", Objects.requireNonNullElse(toConceptId, ""));
        payload.put("name", Objects.requireNonNullElse(name, ""));
        payload.put("cardinality", Objects.requireNonNullElse(cardinality, ""));
        payload.put("definition", Objects.requireNonNullElse(definition, ""));
        payload.put("table_relation_id", Objects.requireNonNullElse(tableRelationId, ""));
        return HashUtils.sha256Hex(JsonUtils.toJson(payload));
    }

    private ConceptPO requireConcept(String subjectId, String id) {
        return concepts.findByIdAndSubjectId(id, subjectId)
            .orElseThrow(() -> new DatiException(ErrorCode.SM_CONCEPT_NOT_FOUND, id));
    }

    private ConceptRelationPO requireRelation(String subjectId, String id) {
        return relations.findByIdAndSubjectId(id, subjectId)
            .orElseThrow(() -> new DatiException(ErrorCode.SM_CONCEPT_RELATION_NOT_FOUND, id));
    }

    private void requireColumn(String tableId, String column) {
        if (!columns.existsByTableIdAndName(tableId, column)) {
            throw new DatiException(ErrorCode.SM_CONCEPT_COLUMN_INVALID, column);
        }
    }
}
