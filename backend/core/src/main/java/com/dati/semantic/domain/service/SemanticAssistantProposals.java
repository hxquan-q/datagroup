package com.dati.semantic.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.JsonUtils;
import com.dati.datasource.domain.model.ColumnInfo;
import com.dati.datasource.domain.model.TableInfo;
import com.dati.datasource.domain.service.ColumnService;
import com.dati.datasource.domain.service.TableService;
import com.dati.datasource.repository.dao.ColumnInfoDAO;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.repository.po.ColumnInfoPO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.model.TableRelation;
import com.dati.semantic.domain.model.Term;
import com.dati.semantic.domain.service.AssistantChatService.Proposal;
import com.dati.semantic.repository.dao.SubjectDAO;
import com.dati.semantic.repository.dao.TableRelationDAO;
import com.dati.semantic.repository.dao.TermDAO;
import com.dati.semantic.repository.po.SubjectPO;
import com.dati.semantic.repository.po.TableRelationPO;
import com.dati.semantic.repository.po.TermPO;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Business terms, table relations and table and column documentation. */
@Service
public class SemanticAssistantProposals implements AssistantProposalHandler {

    private static final Map<String, String> DOCS = Map.of(
        "term_create", "target_id=subject_id, payload={name,description,aliases}",
        "term_delete", "target_id=term_id",
        "relation_create", "target_id=subject_id, payload={fact_table_id,fact_column,dimension_table_id,"
            + "dimension_column,cardinality,description}",
        "relation_update", "target_id=relation_id, "
            + "payload={field:fact_column|dimension_column|cardinality|description,value}",
        "relation_delete", "target_id=relation_id",
        "table_update", "target_id=table_id, payload={field:description|aliases,value}",
        "column_update", "target_id=column_id, payload={field:description|aliases,value}");
    private static final List<String> RELATION_FIELDS =
        List.of("fact_column", "dimension_column", "cardinality", "description");

    private final SubjectDAO subjectDAO;
    private final TermDAO termDAO;
    private final TableRelationDAO tableRelationDAO;
    private final ColumnInfoDAO columnInfoDAO;
    private final TableInfoDAO tableInfoDAO;
    private final TermService termService;
    private final TableRelationService tableRelationService;
    private final TableService tableService;
    private final ColumnService columnService;
    private final PermissionService permissionService;

    public SemanticAssistantProposals(SubjectDAO subjectDAO, TermDAO termDAO, TableRelationDAO tableRelationDAO,
                                      ColumnInfoDAO columnInfoDAO, TableInfoDAO tableInfoDAO, TermService termService,
                                      TableRelationService tableRelationService, TableService tableService,
                                      ColumnService columnService, PermissionService permissionService) {
        this.subjectDAO = subjectDAO;
        this.termDAO = termDAO;
        this.tableRelationDAO = tableRelationDAO;
        this.columnInfoDAO = columnInfoDAO;
        this.tableInfoDAO = tableInfoDAO;
        this.termService = termService;
        this.tableRelationService = tableRelationService;
        this.tableService = tableService;
        this.columnService = columnService;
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
        return switch (kind) {
            case "term_create" -> {
                SubjectPO subject = subject(targetId);
                permissionService.requireSubject(subject, Permission.EDIT);
                String name = required(payload, "name");
                Map<String, Object> spec = new LinkedHashMap<>();
                spec.put("name", name);
                spec.put("description", payload.path("description").asText(""));
                spec.put("aliases", stringList(payload.path("aliases")));
                yield creation(kind, targetId, subject.getName() + " / " + name, spec, reason);
            }
            case "term_delete" -> {
                TermPO term = termDAO.findById(targetId)
                    .orElseThrow(() -> new DatiException(ErrorCode.SM_TERM_NOT_FOUND, targetId));
                permissionService.requireSubject(term.getSubjectId(), Permission.EDIT);
                yield new Proposal(kind, targetId, term.getName(), "delete", term.getName(), "DELETE", reason,
                    version(term.getUpdatedAt()));
            }
            case "relation_create" -> {
                SubjectPO subject = subject(targetId);
                permissionService.requireSubject(subject, Permission.EDIT);
                Map<String, Object> spec = new LinkedHashMap<>();
                spec.put("fact_table_id", required(payload, "fact_table_id"));
                spec.put("fact_column", required(payload, "fact_column"));
                spec.put("dimension_table_id", required(payload, "dimension_table_id"));
                spec.put("dimension_column", required(payload, "dimension_column"));
                spec.put("cardinality", payload.path("cardinality").asText("MANY_TO_ONE"));
                spec.put("description", payload.path("description").asText(""));
                tableRelationService.validateNewRelation(targetId, newRelation(JsonUtils.parseJson(JsonUtils.toJson(spec))));
                yield creation(kind, targetId, subject.getName() + " / " + spec.get("fact_column") + " -> "
                    + spec.get("dimension_column"), spec, reason);
            }
            case "relation_update" -> {
                TableRelationPO relation = relation(targetId);
                permissionService.requireSubject(relation.getSubjectId(), Permission.EDIT);
                String field = payload.path("field").asText("");
                if (!RELATION_FIELDS.contains(field)) {
                    throw invalid("field must be one of " + String.join(", ", RELATION_FIELDS));
                }
                String value = required(payload, "value");
                if ("cardinality".equals(field) && !TableRelationService.CARDINALITIES.contains(value)) {
                    throw invalid("cardinality must be one of "
                        + String.join(", ", TableRelationService.CARDINALITIES));
                }
                yield new Proposal(kind, targetId, relationLabel(relation), field, relationField(relation, field),
                    value, reason, relationVersion(relation));
            }
            case "relation_delete" -> {
                TableRelationPO relation = relation(targetId);
                permissionService.requireSubject(relation.getSubjectId(), Permission.EDIT);
                String label = relationLabel(relation);
                yield new Proposal(kind, targetId, label, "delete", label, "DELETE", reason,
                    version(relation.getUpdatedAt()));
            }
            case "table_update" -> {
                TableInfoPO table = tableInfoDAO.findById(targetId)
                    .orElseThrow(() -> new DatiException(ErrorCode.DS_TABLE_NOT_FOUND, targetId));
                permissionService.requireDataSource(table.getDataSourceId(), Permission.EDIT);
                String field = documentationField(payload);
                yield new Proposal(kind, targetId, tableName(table), field, tableField(table, field),
                    required(payload, "value"), reason, version(table.getUpdatedAt()));
            }
            case "column_update" -> {
                ColumnInfoPO column = columnInfoDAO.findById(targetId)
                    .orElseThrow(() -> new DatiException(ErrorCode.DS_COLUMN_NOT_FOUND, targetId));
                TableInfoPO table = table(column);
                permissionService.requireDataSource(table.getDataSourceId(), Permission.EDIT);
                String field = documentationField(payload);
                yield new Proposal(kind, targetId, table.getName() + "." + column.getName(), field,
                    columnField(column, field), required(payload, "value"), reason, version(column.getUpdatedAt()));
            }
            default -> throw invalid("unsupported kind " + kind);
        };
    }

    @Override
    public Current current(Proposal proposal) {
        String id = proposal.targetId();
        return switch (proposal.kind()) {
            case "term_delete" -> {
                TermPO term = termDAO.lockById(id)
                    .orElseThrow(() -> new DatiException(ErrorCode.SM_TERM_NOT_FOUND, id));
                yield new Current(version(term.getUpdatedAt()), term.getName());
            }
            case "relation_update" -> {
                TableRelationPO relation = relation(id);
                yield new Current(relationVersion(relation), relationField(relation, proposal.field()));
            }
            case "relation_delete" -> {
                TableRelationPO relation = relation(id);
                yield new Current(version(relation.getUpdatedAt()), relationLabel(relation));
            }
            case "table_update" -> {
                TableInfoPO table = tableInfoDAO.lockById(id)
                    .orElseThrow(() -> new DatiException(ErrorCode.DS_TABLE_NOT_FOUND, id));
                yield new Current(version(table.getUpdatedAt()), tableField(table, proposal.field()));
            }
            case "column_update" -> {
                ColumnInfoPO column = columnInfoDAO.lockById(id)
                    .orElseThrow(() -> new DatiException(ErrorCode.DS_COLUMN_NOT_FOUND, id));
                yield new Current(version(column.getUpdatedAt()), columnField(column, proposal.field()));
            }
            default -> null;
        };
    }

    @Override
    public String apply(Proposal proposal, String secret) {
        String id = proposal.targetId();
        return switch (proposal.kind()) {
            case "term_create" -> {
                JsonNode spec = JsonUtils.parseJson(proposal.proposedValue());
                Term term = new Term();
                term.setSubjectId(id);
                term.setName(spec.path("name").asText());
                term.setDescription(spec.path("description").asText(""));
                term.setAliases(stringList(spec.path("aliases")));
                yield termService.createTerm(term).getId();
            }
            case "term_delete" -> {
                termService.deleteTerm(id);
                yield null;
            }
            case "relation_create" -> tableRelationService.createRelation(id,
                newRelation(JsonUtils.parseJson(proposal.proposedValue()))).getId();
            case "relation_update" -> {
                TableRelation patch = new TableRelation();
                String value = proposal.proposedValue();
                switch (proposal.field()) {
                    case "fact_column" -> patch.setFactColumn(value);
                    case "dimension_column" -> patch.setDimensionColumn(value);
                    case "cardinality" -> patch.setCardinality(value);
                    default -> patch.setDescription(value);
                }
                tableRelationService.updateRelation(id, patch);
                yield null;
            }
            case "relation_delete" -> {
                tableRelationService.deleteRelation(id);
                yield null;
            }
            case "table_update" -> {
                TableInfoPO table = tableInfoDAO.findById(id)
                    .orElseThrow(() -> new DatiException(ErrorCode.DS_TABLE_NOT_FOUND, id));
                // The table update writes description and aliases together, so the field not proposed keeps its value.
                TableInfo patch = new TableInfo();
                boolean description = "description".equals(proposal.field());
                patch.setDescription(description ? proposal.proposedValue() : table.getDescription());
                patch.setAliases(description ? table.getAliases()
                    : CatalogFieldProposals.splitAliases(proposal.proposedValue()));
                tableService.updateTable(table.getDataSourceId(), id, patch);
                yield null;
            }
            case "column_update" -> {
                ColumnInfoPO column = columnInfoDAO.findById(id)
                    .orElseThrow(() -> new DatiException(ErrorCode.DS_COLUMN_NOT_FOUND, id));
                TableInfoPO table = table(column);
                ColumnInfo patch = new ColumnInfo();
                if ("description".equals(proposal.field())) {
                    patch.setDescription(proposal.proposedValue());
                } else {
                    patch.setAliases(CatalogFieldProposals.splitAliases(proposal.proposedValue()));
                }
                columnService.updateColumn(table.getDataSourceId(), table.getId(), column.getId(), patch);
                yield null;
            }
            default -> throw invalid("unsupported kind " + proposal.kind());
        };
    }

    private SubjectPO subject(String id) {
        return subjectDAO.findById(id).orElseThrow(() -> new DatiException(ErrorCode.SM_SUBJECT_NOT_FOUND, id));
    }

    private TableRelationPO relation(String id) {
        return tableRelationDAO.findById(id).orElseThrow(() -> new DatiException(ErrorCode.NOT_FOUND, id));
    }

    private TableInfoPO table(ColumnInfoPO column) {
        return tableInfoDAO.findById(column.getTableId())
            .orElseThrow(() -> new DatiException(ErrorCode.DS_TABLE_NOT_FOUND, column.getTableId()));
    }

    private static TableRelation newRelation(JsonNode spec) {
        TableRelation relation = new TableRelation();
        relation.setFactTableId(spec.path("fact_table_id").asText());
        relation.setFactColumn(spec.path("fact_column").asText());
        relation.setDimensionTableId(spec.path("dimension_table_id").asText());
        relation.setDimensionColumn(spec.path("dimension_column").asText());
        relation.setCardinality(spec.path("cardinality").asText("MANY_TO_ONE"));
        relation.setDescription(spec.path("description").asText(""));
        return relation;
    }

    private static Proposal creation(String kind, String targetId, String targetName, Map<String, Object> spec,
                                     String reason) {
        return new Proposal(kind, targetId, targetName, "create", "", JsonUtils.toJson(spec), reason, "new");
    }

    private static String version(Instant updatedAt) {
        return Objects.toString(updatedAt);
    }

    private static String relationVersion(TableRelationPO relation) {
        return relation.getRevision() + "@" + relation.getUpdatedAt();
    }

    /** The documented field a table or column proposal edits: description or aliases. */
    private static String documentationField(JsonNode payload) {
        String field = payload.path("field").asText("");
        if (!"description".equals(field) && !"aliases".equals(field)) {
            throw invalid("field must be description or aliases");
        }
        return field;
    }

    private static String tableField(TableInfoPO table, String field) {
        return "description".equals(field) ? nullSafe(table.getDescription())
            : table.getAliases() == null ? "" : String.join(",", table.getAliases());
    }

    private static String columnField(ColumnInfoPO column, String field) {
        return "description".equals(field) ? nullSafe(column.getDescription())
            : column.getAliases() == null ? "" : String.join(",", column.getAliases());
    }

    private static String relationField(TableRelationPO relation, String field) {
        return nullSafe(switch (field) {
            case "fact_column" -> relation.getFactColumn();
            case "dimension_column" -> relation.getDimensionColumn();
            case "cardinality" -> relation.getCardinality();
            default -> relation.getDescription();
        });
    }

    private static String relationLabel(TableRelationPO relation) {
        return relation.getFactColumn() + " -> " + relation.getDimensionColumn();
    }

    /** The name users see for a table: schema.table, or the bare name when the table has no schema. */
    static String tableName(TableInfoPO table) {
        String schema = table.getSchema();
        return schema == null || schema.isBlank() ? table.getName() : schema + "." + table.getName();
    }

    static String required(JsonNode payload, String field) {
        String value = payload.path(field).asText("").trim();
        if (value.isEmpty()) {
            throw invalid(field + " is required");
        }
        return value;
    }

    /** Reads a list given either as a JSON array or as one comma-separated string, dropping blanks and repeats. */
    static List<String> stringList(JsonNode node) {
        if (node.isTextual()) {
            return CatalogFieldProposals.splitAliases(node.asText(""));
        }
        List<String> result = new ArrayList<>();
        for (JsonNode item : node) {
            String text = item.asText("").trim();
            if (!text.isEmpty() && !result.contains(text)) {
                result.add(text);
            }
        }
        return result;
    }

    private static String nullSafe(String value) {
        return value == null ? "" : value;
    }

    private static DatiException invalid(String message) {
        return new DatiException(ErrorCode.SM_ASSISTANT_INVALID_DRAFT, message);
    }
}
