package com.dati.semantic.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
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
        OntologyMapper.applyConcept(po, concept, subjectTable);
        try {
            return OntologyMapper.toConcept(concepts.saveAndFlush(po));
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
        OntologyMapper.applyRelation(po, relation);
        return OntologyMapper.toRelation(relations.saveAndFlush(po));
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
