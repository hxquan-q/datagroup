package com.dati.semantic.domain.service;

import com.dati.semantic.search.SemanticSearchEngine;
import com.dati.auth.authentication.User;
import com.dati.auth.domain.service.UserGroupService;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.StringUtils;
import com.dati.datasource.domain.model.TableInfo;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.repository.mapper.TableMapper;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.model.ResourceType;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.model.Subject;
import com.dati.semantic.repository.dao.ConceptDAO;
import com.dati.semantic.repository.dao.ConceptRelationDAO;
import com.dati.semantic.repository.dao.MetricDAO;
import com.dati.semantic.repository.dao.SubjectDAO;
import com.dati.semantic.repository.dao.SubjectTableDAO;
import com.dati.semantic.repository.dao.TermDAO;
import com.dati.semantic.repository.dao.TermRelationDAO;
import com.dati.semantic.repository.dao.TableRelationDAO;
import com.dati.semantic.repository.dao.ValidationCaseDAO;
import com.dati.semantic.repository.mapper.SubjectMapper;
import com.dati.semantic.repository.mapper.SemanticDocumentMapper;
import com.dati.semantic.repository.po.ConceptPO;
import com.dati.semantic.repository.po.SubjectPO;
import com.dati.semantic.repository.po.SubjectTablePO;
import com.dati.semantic.repository.po.TableRelationPO;
import com.dati.semantic.repository.po.TermPO;
import com.dati.semantic.server.pojo.vo.SubjectAvailableTableVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@Slf4j
public class SubjectService {

    private final SubjectDAO subjectDAO;
    private final SubjectTableDAO subjectTableDAO;
    private final MetricDAO metricDAO;
    private final TableRelationDAO tableRelationDAO;
    private final ValidationCaseDAO validationCaseDAO;
    private final TermDAO termDAO;
    private final TermRelationDAO termRelationDAO;
    private final TableInfoDAO tableInfoDAO;
    private final ConceptDAO conceptDAO;
    private final ConceptRelationDAO conceptRelationDAO;
    private final SemanticSearchEngine semanticIndexService;
    private final PermissionService permissionService;
    private final UserGroupService userGroupService;

    public SubjectService(SubjectDAO subjectDAO, SubjectTableDAO subjectTableDAO,
                          MetricDAO metricDAO, TableRelationDAO tableRelationDAO, ValidationCaseDAO validationCaseDAO,
                          TermDAO termDAO, TermRelationDAO termRelationDAO,
                          TableInfoDAO tableInfoDAO, ConceptDAO conceptDAO, ConceptRelationDAO conceptRelationDAO,
                          SemanticSearchEngine semanticIndexService,
                          PermissionService permissionService, UserGroupService userGroupService) {
        this.subjectDAO = subjectDAO;
        this.subjectTableDAO = subjectTableDAO;
        this.metricDAO = metricDAO;
        this.tableRelationDAO = tableRelationDAO;
        this.validationCaseDAO = validationCaseDAO;
        this.termDAO = termDAO;
        this.termRelationDAO = termRelationDAO;
        this.tableInfoDAO = tableInfoDAO;
        this.conceptDAO = conceptDAO;
        this.conceptRelationDAO = conceptRelationDAO;
        this.semanticIndexService = semanticIndexService;
        this.permissionService = permissionService;
        this.userGroupService = userGroupService;
    }

    @Transactional
    public Subject createSubject(Subject subject) {
        if (subject.getDatasourceId() != null) {
            permissionService.requireDataSource(subject.getDatasourceId(), Permission.VIEW);
        }
        SubjectPO subjectPO = SubjectMapper.toPO(subject);
        // Flush before indexing so DB errors surface before the derived document is written.
        subjectDAO.saveAndFlush(subjectPO);

        semanticIndexService.save(SemanticDocumentMapper.fromSubject(subjectPO));

        return SubjectMapper.toSubject(subjectPO);
    }

    @Transactional
    public Subject updateSubject(String id, Subject subject) {
        SubjectPO subjectPO = subjectDAO.findById(id)
                .orElseThrow(() -> new DatiException(ErrorCode.SM_SUBJECT_NOT_FOUND, id));
        permissionService.requireCurrentUser(ResourceType.SUBJECT, id, Permission.EDIT, subjectPO.getCreatedBy());

        if (subject.getName() != null) {
            subjectPO.setName(subject.getName());
        }
        if (subject.getDescription() != null) {
            subjectPO.setDescription(subject.getDescription());
        }
        if (subject.getAliases() != null) {
            subjectPO.setAliases(subject.getAliases());
        }
        if (subject.getUpdatedBy() != null) {
            subjectPO.setUpdatedBy(subject.getUpdatedBy());
        }
        // Flush before re-indexing for the same reason as create.
        subjectDAO.saveAndFlush(subjectPO);

        semanticIndexService.save(SemanticDocumentMapper.fromSubject(subjectPO));

        return SubjectMapper.toSubject(subjectPO);
    }

    @Transactional
    public void deleteSubject(String id) {
        SubjectPO subjectPO = subjectDAO.findById(id)
                .orElseThrow(() -> new DatiException(ErrorCode.SM_SUBJECT_NOT_FOUND, id));
        permissionService.requireCurrentUser(ResourceType.SUBJECT, id, Permission.EDIT, subjectPO.getCreatedBy());

        List<String> termIds = termDAO.findBySubjectId(id).stream()
                .map(TermPO::getId)
                .toList();
        if (!termIds.isEmpty()) {
            termRelationDAO.deleteByTermIdIn(termIds);
        }
        termDAO.deleteBySubjectId(id);
        subjectTableDAO.deleteBySubjectId(id);
        metricDAO.deleteBySubjectId(id);
        tableRelationDAO.deleteBySubjectId(id);
        validationCaseDAO.deleteBySubjectId(id);
        subjectDAO.deleteById(id);
        // Flush the cascade before removing the derived subject/term documents.
        subjectDAO.flush();
        permissionService.onResourceDeleted(ResourceType.SUBJECT, id);
        semanticIndexService.deleteBySubjectId(id);
    }

    @Transactional
    public void addTableToSubject(String subjectId, String tableId) {
        SubjectPO subjectPO = subjectDAO.findById(subjectId)
                .orElseThrow(() -> new DatiException(ErrorCode.SM_SUBJECT_NOT_FOUND, subjectId));
        permissionService.requireCurrentUser(ResourceType.SUBJECT, subjectId, Permission.EDIT, subjectPO.getCreatedBy());

        TableInfoPO tableInfoPO = tableInfoDAO.findById(tableId)
                .orElseThrow(() -> new DatiException(ErrorCode.DS_TABLE_NOT_FOUND, tableId));

        if (!subjectPO.getDatasourceId().equals(tableInfoPO.getDataSourceId())) {
            throw new DatiException(ErrorCode.SM_TABLE_NOT_IN_SUBJECT, tableInfoPO.getName(), subjectId);
        }

        if (subjectTableDAO.existsBySubjectIdAndTableId(subjectId, tableId)) {
            throw new DatiException(ErrorCode.SM_TABLE_ALREADY_ASSOCIATED, tableInfoPO.getName(), subjectId);
        }

        SubjectTablePO subjectTablePO = new SubjectTablePO();
        subjectTablePO.setSubjectId(subjectId);
        subjectTablePO.setTableId(tableId);
        subjectTableDAO.save(subjectTablePO);
    }

    @Transactional
    public void removeTableFromSubject(String subjectId, String tableId) {
        SubjectPO subjectPO = subjectDAO.findById(subjectId)
                .orElseThrow(() -> new DatiException(ErrorCode.SM_SUBJECT_NOT_FOUND, subjectId));
        permissionService.requireCurrentUser(ResourceType.SUBJECT, subjectId, Permission.EDIT, subjectPO.getCreatedBy());
        subjectTableDAO.findBySubjectIdAndTableId(subjectId, tableId)
                .orElseThrow(() -> new DatiException(ErrorCode.SM_ASSOCIATION_NOT_FOUND, subjectId, tableId));

        // Terms may only reference tables inside the subject, so their relations
        // to the removed table would otherwise become dangling.
        List<String> termIds = termDAO.findBySubjectId(subjectId).stream()
                .map(TermPO::getId)
                .toList();
        if (!termIds.isEmpty()) {
            int removed = termRelationDAO.deleteByTermIdInAndTableId(termIds, tableId);
            if (removed > 0) {
                log.info("Removed {} term relation(s) of table {} from subject {}", removed, tableId, subjectId);
            }
        }

        var affectedRelations = tableRelationDAO.findBySubjectId(subjectId).stream()
                .filter(relation -> tableId.equals(relation.getFactTableId()) || tableId.equals(relation.getDimensionTableId()))
                .toList();
        tableRelationDAO.deleteAll(affectedRelations);
        subjectTableDAO.deleteBySubjectIdAndTableId(subjectId, tableId);
    }

    /**
     * How many objects {@link #deleteSubject} removes with the subject, by kind; kinds with none are left out.
     * Concepts and concept relations go with the subject tables and table relations through cascading foreign keys.
     */
    @Transactional(readOnly = true)
    public Map<String, Integer> deletionImpact(String subjectId) {
        List<String> termIds = termDAO.findBySubjectId(subjectId).stream().map(TermPO::getId).toList();
        Map<String, Integer> counts = new LinkedHashMap<>();
        counts.put("tables", subjectTableDAO.findBySubjectId(subjectId).size());
        counts.put("terms", termIds.size());
        counts.put("term_relations", termIds.isEmpty() ? 0 : termRelationDAO.findByTermIdIn(termIds).size());
        counts.put("metrics", metricDAO.findBySubjectId(subjectId).size());
        counts.put("validation_cases", validationCaseDAO.findBySubjectId(subjectId).size());
        counts.put("table_relations", tableRelationDAO.findBySubjectId(subjectId).size());
        counts.put("concepts", conceptDAO.findBySubjectId(subjectId).size());
        counts.put("concept_relations", conceptRelationDAO.findBySubjectId(subjectId).size());
        counts.values().removeIf(count -> count == 0);
        return counts;
    }

    /**
     * How many objects {@link #removeTableFromSubject} removes along with these tables, by kind; kinds with none are
     * left out. Concepts on the tables, and concept relations on those concepts or joins, go through cascading
     * foreign keys.
     */
    @Transactional(readOnly = true)
    public Map<String, Integer> tableRemovalImpact(String subjectId, Collection<String> tableIds) {
        List<String> termIds = termDAO.findBySubjectId(subjectId).stream().map(TermPO::getId).toList();
        Set<String> relations = tableRelationDAO.findBySubjectId(subjectId).stream()
                .filter(relation -> tableIds.contains(relation.getFactTableId())
                        || tableIds.contains(relation.getDimensionTableId()))
                .map(TableRelationPO::getId)
                .collect(Collectors.toSet());
        Set<String> concepts = conceptDAO.findBySubjectId(subjectId).stream()
                .filter(concept -> tableIds.contains(concept.getSubjectTable().getTableId()))
                .map(ConceptPO::getId)
                .collect(Collectors.toSet());
        Map<String, Integer> counts = new LinkedHashMap<>();
        counts.put("term_relations", termIds.isEmpty() ? 0 : (int) termRelationDAO.findByTermIdIn(termIds).stream()
                .filter(relation -> tableIds.contains(relation.getTableId()))
                .count());
        counts.put("table_relations", relations.size());
        counts.put("concepts", concepts.size());
        counts.put("concept_relations", (int) conceptRelationDAO.findBySubjectId(subjectId).stream()
                .filter(relation -> concepts.contains(relation.getFromConceptId())
                        || concepts.contains(relation.getToConceptId())
                        || relations.contains(relation.getTableRelationId()))
                .count());
        counts.values().removeIf(count -> count == 0);
        return counts;
    }

    /**
     * 查询 Subject 列表。
     * keyword 非空时同时按 ID 前缀匹配（区分大小写）或名称模糊匹配（忽略大小写）。
     */
    @Transactional(readOnly = true)
    public Page<Subject> getSubjects(@Nullable String keyword, Pageable pageable) {
        User user = RequestContext.getUser();
        Page<SubjectPO> pos;
        if (permissionService.isAdmin(user.getName())) {
            pos = StringUtils.isEmpty(keyword)
                    ? subjectDAO.findAll(pageable)
                    : subjectDAO.findByKeyword(keyword, pageable);
        } else {
            var groupIds = userGroupService.groupIdsOf(user.getId());
            pos = StringUtils.isEmpty(keyword)
                    ? subjectDAO.findAllAccessible(user.getId(), groupIds, pageable)
                    : subjectDAO.findByKeywordAndAccessible(keyword, user.getId(), groupIds, pageable);
        }
        return pos.map(SubjectMapper::toSubject);
    }

    @Transactional(readOnly = true)
    public List<SubjectAvailableTableVO> getAvailableTables(String subjectId, String schema) {
        SubjectPO subjectPO = subjectDAO.findById(subjectId)
                .orElseThrow(() -> new DatiException(ErrorCode.SM_SUBJECT_NOT_FOUND, subjectId));
        permissionService.requireCurrentUser(ResourceType.SUBJECT, subjectId, Permission.VIEW, subjectPO.getCreatedBy());

        List<SubjectTablePO> linkedTables = subjectTableDAO.findBySubjectId(subjectId);
        List<String> linkedTableIds = linkedTables.stream()
                .map(SubjectTablePO::getTableId)
                .toList();

        List<TableInfoPO> allTables = tableInfoDAO.findByDataSourceIdAndSchema(subjectPO.getDatasourceId(), schema);

        return allTables.stream()
                .filter(table -> !linkedTableIds.contains(table.getId()))
                .map(table -> {
                    SubjectAvailableTableVO vo = new SubjectAvailableTableVO();
                    vo.setTableId(table.getId());
                    vo.setTableName(table.getName());
                    vo.setSchema(table.getSchema());
                    vo.setDescription(table.getDescription());
                    return vo;
                })
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public Page<TableInfo> getTablesBySubjectId(
            String subjectId, @Nullable String keyword, Pageable pageable) {
        SubjectPO subjectPO = subjectDAO.findById(subjectId)
                .orElseThrow(() -> new DatiException(ErrorCode.SM_SUBJECT_NOT_FOUND, subjectId));
        permissionService.requireCurrentUser(ResourceType.SUBJECT, subjectId, Permission.VIEW, subjectPO.getCreatedBy());

        return (StringUtils.isEmpty(keyword)
                ? subjectTableDAO.findTablesBySubjectId(subjectId, pageable)
                : subjectTableDAO.findTablesBySubjectIdAndNameContaining(subjectId, keyword, pageable))
                .map(TableMapper::toTableInfo);
    }

    @Transactional(readOnly = true)
    public List<Subject> getSubjectsByIds(Collection<String> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        return subjectDAO.findAllById(ids).stream()
                .map(SubjectMapper::toSubject)
                .toList();
    }

    @Transactional(readOnly = true)
    public Subject getSubjectById(String id) {
        SubjectPO subjectPO = subjectDAO.findById(id)
                .orElseThrow(() -> new DatiException(ErrorCode.SM_SUBJECT_NOT_FOUND, id));
        permissionService.requireCurrentUser(ResourceType.SUBJECT, id, Permission.VIEW, subjectPO.getCreatedBy());
        return SubjectMapper.toSubject(subjectPO);
    }

}
