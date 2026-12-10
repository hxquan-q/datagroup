package com.dati.semantic.domain.service;

import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.JsonUtils;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.model.Subject;
import com.dati.semantic.domain.service.AssistantChatService.Proposal;
import com.dati.semantic.repository.dao.SubjectDAO;
import com.dati.semantic.repository.dao.SubjectTableDAO;
import com.dati.semantic.repository.po.SubjectPO;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static com.dati.semantic.domain.service.SemanticAssistantProposals.required;
import static com.dati.semantic.domain.service.SemanticAssistantProposals.stringList;
import static com.dati.semantic.domain.service.SemanticAssistantProposals.tableName;

/**
 * Subjects and the tables they model. Deleting a subject or removing tables shows, in the current value, how many
 * dependent objects go with them; a different count at confirmation is a conflict like a changed version.
 */
@Service
public class SubjectAssistantProposals implements AssistantProposalHandler {

    private static final Map<String, String> DOCS = Map.of(
        "subject_create", "target_id=datasource_id, payload={name,description,table_ids}",
        "subject_update", "target_id=subject_id, payload={field:name|description,value}",
        "subject_tables_add", "target_id=subject_id, payload={table_ids}",
        "subject_tables_remove", "target_id=subject_id, payload={table_ids}; also deletes joins and term links on them",
        "subject_delete", "target_id=subject_id; also deletes its terms, metrics and joins");

    private final SubjectDAO subjectDAO;
    private final SubjectTableDAO subjectTableDAO;
    private final TableInfoDAO tableInfoDAO;
    private final SubjectService subjectService;
    private final PermissionService permissionService;

    public SubjectAssistantProposals(SubjectDAO subjectDAO, SubjectTableDAO subjectTableDAO, TableInfoDAO tableInfoDAO,
                                     SubjectService subjectService, PermissionService permissionService) {
        this.subjectDAO = subjectDAO;
        this.subjectTableDAO = subjectTableDAO;
        this.tableInfoDAO = tableInfoDAO;
        this.subjectService = subjectService;
        this.permissionService = permissionService;
    }

    @Override
    public Set<String> kinds() {
        return DOCS.keySet();
    }

    @Override
    public String describe(String kind) {
        return DOCS.get(kind);
    }

    @Override
    public Proposal propose(String kind, String targetId, JsonNode payload, String reason) {
        if ("subject_create".equals(kind)) {
            String name = required(payload, "name");
            if (targetId.isBlank()) {
                throw invalid("target_id must be the datasource id");
            }
            permissionService.requireDataSource(targetId, Permission.VIEW);
            List<TableInfoPO> tables = tables(payload.path("table_ids"), targetId);
            Map<String, Object> spec = new LinkedHashMap<>();
            spec.put("name", name);
            spec.put("description", payload.path("description").asText(""));
            spec.put("datasource_id", targetId);
            spec.putAll(tableSpec(tables));
            return new Proposal(kind, targetId, name, "create", "", JsonUtils.toJson(spec), reason, "new");
        }
        SubjectPO subject = subject(targetId);
        permissionService.requireSubject(subject, Permission.EDIT);
        return switch (kind) {
            case "subject_update" -> {
                String field = payload.path("field").asText("");
                if (!"name".equals(field) && !"description".equals(field)) {
                    throw invalid("field must be name or description");
                }
                yield new Proposal(kind, targetId, subject.getName(), field, subjectField(subject, field),
                    required(payload, "value"), reason, version(subject));
            }
            case "subject_tables_add" -> {
                List<TableInfoPO> tables = requiredTables(payload, subject);
                List<String> present = tables.stream()
                    .filter(table -> subjectTableDAO.existsBySubjectIdAndTableId(targetId, table.getId()))
                    .map(SemanticAssistantProposals::tableName).toList();
                if (!present.isEmpty()) {
                    throw invalid("already in the subject: " + String.join(", ", present));
                }
                yield new Proposal(kind, targetId, subject.getName(), "add_tables", "",
                    JsonUtils.toJson(tableSpec(tables)), reason, version(subject));
            }
            case "subject_tables_remove" -> {
                List<TableInfoPO> tables = requiredTables(payload, subject);
                List<String> absent = tables.stream()
                    .filter(table -> !subjectTableDAO.existsBySubjectIdAndTableId(targetId, table.getId()))
                    .map(SemanticAssistantProposals::tableName).toList();
                if (!absent.isEmpty()) {
                    throw invalid("not in the subject: " + String.join(", ", absent));
                }
                List<String> ids = tables.stream().map(TableInfoPO::getId).toList();
                yield new Proposal(kind, targetId, subject.getName(), "remove_tables",
                    JsonUtils.toJson(subjectService.tableRemovalImpact(targetId, ids)),
                    JsonUtils.toJson(tableSpec(tables)), reason, version(subject));
            }
            case "subject_delete" -> new Proposal(kind, targetId, subject.getName(), "delete",
                JsonUtils.toJson(subjectService.deletionImpact(targetId)), "DELETE", reason, version(subject));
            default -> throw invalid("unsupported kind " + kind);
        };
    }

    @Override
    public Current current(Proposal proposal) {
        String id = proposal.targetId();
        return switch (proposal.kind()) {
            case "subject_update" -> {
                SubjectPO subject = subject(id);
                yield new Current(version(subject), subjectField(subject, proposal.field()));
            }
            case "subject_tables_add" -> new Current(version(subject(id)), "");
            case "subject_tables_remove" -> new Current(version(subject(id)),
                JsonUtils.toJson(subjectService.tableRemovalImpact(id, tableIds(proposal))));
            case "subject_delete" -> new Current(version(subject(id)),
                JsonUtils.toJson(subjectService.deletionImpact(id)));
            default -> null;
        };
    }

    @Override
    public String apply(Proposal proposal, String secret) {
        String id = proposal.targetId();
        switch (proposal.kind()) {
            case "subject_create" -> {
                JsonNode spec = JsonUtils.parseJson(proposal.proposedValue());
                Subject subject = new Subject();
                subject.setName(spec.path("name").asText());
                subject.setDescription(spec.path("description").asText(""));
                subject.setDatasourceId(spec.path("datasource_id").asText());
                subject.setCreatedBy(RequestContext.currentUserId());
                subject.setUpdatedBy(RequestContext.currentUserId());
                String created = subjectService.createSubject(subject).getId();
                tableIds(proposal).forEach(tableId -> subjectService.addTableToSubject(created, tableId));
                return created;
            }
            case "subject_update" -> {
                Subject patch = new Subject();
                patch.setAliases(null);
                if ("name".equals(proposal.field())) {
                    patch.setName(proposal.proposedValue());
                } else {
                    patch.setDescription(proposal.proposedValue());
                }
                subjectService.updateSubject(id, patch);
            }
            case "subject_tables_add" -> tableIds(proposal).forEach(tableId -> subjectService.addTableToSubject(id, tableId));
            case "subject_tables_remove" ->
                tableIds(proposal).forEach(tableId -> subjectService.removeTableFromSubject(id, tableId));
            case "subject_delete" -> subjectService.deleteSubject(id);
            default -> throw invalid("unsupported kind " + proposal.kind());
        }
        return null;
    }

    private SubjectPO subject(String id) {
        return subjectDAO.findById(id).orElseThrow(() -> new DatiException(ErrorCode.SM_SUBJECT_NOT_FOUND, id));
    }

    private List<TableInfoPO> requiredTables(JsonNode payload, SubjectPO subject) {
        List<TableInfoPO> tables = tables(payload.path("table_ids"), subject.getDatasourceId());
        if (tables.isEmpty()) {
            throw invalid("table_ids is required");
        }
        return tables;
    }

    /** The tables the ids name, each once; every one must exist and belong to the datasource. */
    private List<TableInfoPO> tables(JsonNode ids, String datasourceId) {
        List<TableInfoPO> tables = new ArrayList<>();
        List<String> foreign = new ArrayList<>();
        for (String id : stringList(ids)) {
            TableInfoPO table = tableInfoDAO.findById(id)
                .orElseThrow(() -> new DatiException(ErrorCode.DS_TABLE_NOT_FOUND, id));
            if (!datasourceId.equals(table.getDataSourceId())) {
                foreign.add(tableName(table));
            }
            tables.add(table);
        }
        if (!foreign.isEmpty()) {
            throw invalid("not in the subject's datasource: " + String.join(", ", foreign));
        }
        return tables;
    }

    private static Map<String, Object> tableSpec(List<TableInfoPO> tables) {
        Map<String, Object> spec = new LinkedHashMap<>();
        spec.put("tables", tables.stream().map(SemanticAssistantProposals::tableName).toList());
        spec.put("table_ids", tables.stream().map(TableInfoPO::getId).toList());
        return spec;
    }

    private static List<String> tableIds(Proposal proposal) {
        return stringList(JsonUtils.parseJson(proposal.proposedValue()).path("table_ids"));
    }

    private static String version(SubjectPO subject) {
        return Objects.toString(subject.getUpdatedAt());
    }

    private static String subjectField(SubjectPO subject, String field) {
        String value = "name".equals(field) ? subject.getName() : subject.getDescription();
        return value == null ? "" : value;
    }

    private static DatiException invalid(String message) {
        return new DatiException(ErrorCode.SM_ASSISTANT_INVALID_DRAFT, message);
    }
}
