package com.dati.semantic.domain.service;

import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.JsonUtils;
import com.dati.datasource.domain.model.ColumnInfo;
import com.dati.datasource.domain.service.ColumnService;
import com.dati.datasource.repository.dao.ColumnInfoDAO;
import com.dati.datasource.repository.dao.DataSourceDAO;
import com.dati.datasource.repository.dao.TableForeignKeyDAO;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.repository.po.ColumnInfoPO;
import com.dati.datasource.repository.po.DataSourcePO;
import com.dati.datasource.repository.po.TableForeignKeyPO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.model.ResourceType;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.model.Subject;
import com.dati.semantic.domain.model.TableRelation;
import com.dati.semantic.domain.model.Term;
import com.dati.semantic.domain.service.AssistantChatService.Proposal;
import com.dati.semantic.repository.dao.AssistantModelDAO;
import com.dati.semantic.repository.dao.AssistantProviderDAO;
import com.dati.semantic.repository.dao.SubjectDAO;
import com.dati.semantic.repository.dao.SubjectTableDAO;
import com.dati.semantic.repository.dao.TableRelationDAO;
import com.dati.semantic.repository.dao.TermDAO;
import com.dati.semantic.repository.po.AssistantModelPO;
import com.dati.semantic.repository.po.AssistantProviderPO;
import com.dati.semantic.repository.po.SubjectPO;
import com.dati.semantic.repository.po.TableRelationPO;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Platform configuration and metadata governance tools exposed exclusively to
 * the floating Platform Assistant. All mutations produce proposals that require
 * explicit user confirmation before being applied through domain services.
 */
@Service
public class PlatformAssistantTools {

    private static final int MAX_TABLES = 50;
    public static final Set<String> PLATFORM_PROPOSAL_KINDS = Set.of(
        "subject_create", "subject_update",
        "term_create", "term_delete",
        "relation_create", "relation_delete",
        "column_update",
        "provider_create", "provider_model_create"
    );
    public static final Set<String> PLATFORM_TOOL_NAMES = Set.of(
        "list_datasources", "list_tables", "inspect_table_schema",
        "list_table_relations", "list_ontology", "list_model_providers", "propose_platform_action"
    );

    private final DataSourceDAO dataSourceDAO;
    private final TableInfoDAO tableInfoDAO;
    private final ColumnInfoDAO columnInfoDAO;
    private final TableForeignKeyDAO tableForeignKeyDAO;
    private final SubjectDAO subjectDAO;
    private final SubjectTableDAO subjectTableDAO;
    private final TableRelationDAO tableRelationDAO;
    private final TermDAO termDAO;
    private final AssistantProviderDAO providerDAO;
    private final AssistantModelDAO modelDAO;
    private final SubjectService subjectService;
    private final TermService termService;
    private final TableRelationService tableRelationService;
    private final ColumnService columnService;
    private final PermissionService permissionService;
    private final OntologyAssistantProposals ontologyProposals;
    private final OntologyGraphService ontologyGraph;

    public PlatformAssistantTools(
            DataSourceDAO dataSourceDAO, TableInfoDAO tableInfoDAO,
            ColumnInfoDAO columnInfoDAO, TableForeignKeyDAO tableForeignKeyDAO,
            SubjectDAO subjectDAO, SubjectTableDAO subjectTableDAO,
            TableRelationDAO tableRelationDAO, TermDAO termDAO,
            AssistantProviderDAO providerDAO, AssistantModelDAO modelDAO,
            SubjectService subjectService, TermService termService,
            TableRelationService tableRelationService, ColumnService columnService,
            PermissionService permissionService, OntologyAssistantProposals ontologyProposals,
            OntologyGraphService ontologyGraph) {
        this.dataSourceDAO = dataSourceDAO;
        this.tableInfoDAO = tableInfoDAO;
        this.columnInfoDAO = columnInfoDAO;
        this.tableForeignKeyDAO = tableForeignKeyDAO;
        this.subjectDAO = subjectDAO;
        this.subjectTableDAO = subjectTableDAO;
        this.tableRelationDAO = tableRelationDAO;
        this.termDAO = termDAO;
        this.providerDAO = providerDAO;
        this.modelDAO = modelDAO;
        this.subjectService = subjectService;
        this.termService = termService;
        this.tableRelationService = tableRelationService;
        this.columnService = columnService;
        this.permissionService = permissionService;
        this.ontologyProposals = ontologyProposals;
        this.ontologyGraph = ontologyGraph;
    }

    public boolean handlesProposal(String kind) {
        return kind != null && (PLATFORM_PROPOSAL_KINDS.contains(kind) || OntologyAssistantProposals.KINDS.contains(kind));
    }

    public String listOntology(String subjectId) {
        if (subjectId.isBlank()) return "{\"error\":\"subject_id is required\"}";
        return JsonUtils.toJson(ontologyGraph.readDraft(subjectId));
    }

    public String listDatasources() {
        var user = RequestContext.getUser();
        List<Map<String, Object>> rows = new ArrayList<>();
        for (DataSourcePO po : dataSourceDAO.findAll()) {
            if (user != null && permissionService.can(
                    user.getId(), user.getName(), ResourceType.DATA_SOURCE, po.getId(), Permission.VIEW, po.getCreatedBy())) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("id", po.getId());
                row.put("name", nullSafe(po.getName()));
                row.put("type", po.getType() == null ? "" : po.getType().name());
                row.put("default_schema", nullSafe(po.getDefaultSchema()));
                row.put("description", nullSafe(po.getDescription()));
                rows.add(row);
            }
        }
        return JsonUtils.toJson(Map.of("datasources", rows));
    }

    public String listTables(String subjectId, String datasourceId, String keyword) {
        List<TableInfoPO> tables;
        if (subjectId != null && !subjectId.isBlank()) {
            if (!permissionService.canSubject(subjectId, Permission.VIEW)) {
                throw new DatiException(ErrorCode.PERMISSION_DENIED);
            }
            var tableIds = subjectTableDAO.findBySubjectId(subjectId).stream()
                .map(st -> st.getTableId()).toList();
            tables = tableIds.isEmpty() ? List.of() : tableInfoDAO.findAllById(tableIds);
        } else if (datasourceId != null && !datasourceId.isBlank()) {
            permissionService.requireDataSource(datasourceId, Permission.VIEW);
            tables = tableInfoDAO.findByDataSourceId(datasourceId);
        } else {
            return "{\"error\":\"provide subject_id or datasource_id\"}";
        }
        String kw = nullSafe(keyword).trim().toLowerCase(Locale.ROOT);
        List<Map<String, Object>> rows = new ArrayList<>();
        boolean truncated = false;
        for (TableInfoPO t : tables) {
            String aliasText = t.getAliases() == null ? "" : String.join(" ", t.getAliases());
            String haystack = (nullSafe(t.getSchema()) + "." + nullSafe(t.getName()) + " "
                + nullSafe(t.getDescription()) + " " + aliasText).toLowerCase(Locale.ROOT);
            if (!kw.isEmpty() && !haystack.contains(kw)) {
                continue;
            }
            if (rows.size() >= MAX_TABLES) {
                truncated = true;
                break;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", t.getId());
            row.put("datasource_id", nullSafe(t.getDataSourceId()));
            row.put("schema", nullSafe(t.getSchema()));
            row.put("name", nullSafe(t.getName()));
            row.put("description", nullSafe(t.getDescription()));
            row.put("aliases", t.getAliases() == null ? List.of() : t.getAliases());
            rows.add(row);
        }
        return JsonUtils.toJson(Map.of("tables", rows, "truncated", truncated));
    }

    public String inspectTableSchema(String tableId) {
        TableInfoPO table = tableInfoDAO.findById(tableId)
            .orElseThrow(() -> new DatiException(ErrorCode.DS_TABLE_NOT_FOUND, tableId));
        permissionService.requireDataSource(table.getDataSourceId(), Permission.VIEW);
        List<Map<String, Object>> columns = new ArrayList<>();
        for (ColumnInfoPO col : columnInfoDAO.findByTableId(tableId)) {
            Map<String, Object> c = new LinkedHashMap<>();
            c.put("id", col.getId());
            c.put("name", nullSafe(col.getName()));
            c.put("column_type", nullSafe(col.getColumnType()));
            c.put("primary_key", col.isPrimaryKey());
            c.put("unique_key", col.isUniqueKey());
            c.put("description", nullSafe(col.getDescription()));
            c.put("aliases", col.getAliases() == null ? List.of() : col.getAliases());
            columns.add(c);
        }
        List<Map<String, Object>> foreignKeys = new ArrayList<>();
        for (TableForeignKeyPO fk : tableForeignKeyDAO.findByTableId(tableId)) {
            Map<String, Object> f = new LinkedHashMap<>();
            f.put("constraint_name", nullSafe(fk.getName()));
            f.put("key_seq", fk.getKeySeq() == null ? 1 : fk.getKeySeq());
            f.put("column_name", nullSafe(fk.getColumnName()));
            f.put("ref_schema", nullSafe(fk.getRefSchema()));
            f.put("ref_table", nullSafe(fk.getRefTable()));
            f.put("ref_column", nullSafe(fk.getRefColumn()));
            foreignKeys.add(f);
        }
        Map<String, Object> tableSummary = new LinkedHashMap<>();
        tableSummary.put("id", table.getId());
        tableSummary.put("datasource_id", nullSafe(table.getDataSourceId()));
        tableSummary.put("schema", nullSafe(table.getSchema()));
        tableSummary.put("name", nullSafe(table.getName()));
        tableSummary.put("description", nullSafe(table.getDescription()));
        return JsonUtils.toJson(Map.of(
            "table", tableSummary,
            "columns", columns,
            "foreign_keys", foreignKeys
        ));
    }

    public String listTableRelations(String subjectId) {
        if (subjectId == null || subjectId.isBlank()) {
            return "{\"error\":\"subject_id is required\"}";
        }
        if (!permissionService.canSubject(subjectId, Permission.VIEW)) {
            throw new DatiException(ErrorCode.PERMISSION_DENIED);
        }
        List<TableRelationPO> relations = tableRelationDAO.findBySubjectId(subjectId);
        Set<String> tableIds = new LinkedHashSet<>();
        for (TableRelationPO rel : relations) {
            if (rel.getFactTableId() != null) {
                tableIds.add(rel.getFactTableId());
            }
            if (rel.getDimensionTableId() != null) {
                tableIds.add(rel.getDimensionTableId());
            }
        }
        Map<String, String> tableNames = new HashMap<>();
        if (!tableIds.isEmpty()) {
            for (TableInfoPO t : tableInfoDAO.findAllById(tableIds)) {
                tableNames.put(t.getId(), nullSafe(t.getName()));
            }
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (TableRelationPO rel : relations) {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("id", rel.getId());
            r.put("fact_table_id", nullSafe(rel.getFactTableId()));
            r.put("fact_table_name", tableNames.getOrDefault(rel.getFactTableId(), ""));
            r.put("fact_column", nullSafe(rel.getFactColumn()));
            r.put("dimension_table_id", nullSafe(rel.getDimensionTableId()));
            r.put("dimension_table_name", tableNames.getOrDefault(rel.getDimensionTableId(), ""));
            r.put("dimension_column", nullSafe(rel.getDimensionColumn()));
            r.put("cardinality", nullSafe(rel.getCardinality()));
            r.put("description", nullSafe(rel.getDescription()));
            rows.add(r);
        }
        return JsonUtils.toJson(Map.of("relations", rows));
    }

    public String listModelProviders() {
        requireAdmin();
        var modelsByProvider = new HashMap<String, List<Map<String, Object>>>();
        for (AssistantModelPO m : modelDAO.findByDeletedFalse()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", m.getId());
            item.put("model_name", nullSafe(m.getModelName()));
            item.put("is_default", Boolean.TRUE.equals(m.getIsDefault()));
            item.put("enabled", Boolean.TRUE.equals(m.getEnabled()));
            item.put("chat_capable", Boolean.TRUE.equals(m.getChatCapable()));
            modelsByProvider.computeIfAbsent(m.getProviderId(), k -> new ArrayList<>()).add(item);
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (AssistantProviderPO p : providerDAO.findByDeletedFalseOrderByCreatedAtAsc()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", p.getId());
            row.put("name", nullSafe(p.getName()));
            row.put("base_url", nullSafe(p.getBaseUrl()));
            row.put("enabled", Boolean.TRUE.equals(p.getEnabled()));
            row.put("has_api_key", p.getApiKey() != null && !p.getApiKey().isBlank());
            row.put("models", modelsByProvider.getOrDefault(p.getId(), List.of()));
            rows.add(row);
        }
        return JsonUtils.toJson(Map.of("providers", rows));
    }

    public String proposePlatformAction(JsonNode args, List<Proposal> proposals) {
        String kind = args.path("kind").asText("");
        String targetId = args.path("target_id").asText("");
        JsonNode payload = args.path("payload");
        String reason = args.path("reason").asText("");
        if (!handlesProposal(kind)) {
            return "{\"error\":\"unsupported platform action kind\"}";
        }

        Proposal proposal = switch (kind) {
            case "subject_create" -> {
                String name = payload.path("name").asText("").trim();
                if (name.isEmpty() || targetId.isBlank()) {
                    yield null;
                }
                permissionService.requireDataSource(targetId, Permission.VIEW);
                Map<String, Object> spec = new LinkedHashMap<>();
                spec.put("name", name);
                spec.put("description", payload.path("description").asText(""));
                spec.put("datasource_id", targetId);
                yield new Proposal(kind, targetId, name, "create", "", JsonUtils.toJson(spec), reason, "new");
            }
            case "subject_update" -> {
                SubjectPO subject = subjectDAO.findById(targetId)
                    .orElseThrow(() -> new DatiException(ErrorCode.SM_SUBJECT_NOT_FOUND, targetId));
                if (!permissionService.canSubject(targetId, Permission.EDIT)) {
                    throw new DatiException(ErrorCode.PERMISSION_DENIED);
                }
                String field = payload.path("field").asText("");
                String value = payload.path("value").asText("").trim();
                if ((!"name".equals(field) && !"description".equals(field)) || value.isEmpty()) {
                    yield null;
                }
                String current = "name".equals(field) ? nullSafe(subject.getName()) : nullSafe(subject.getDescription());
                yield new Proposal(kind, targetId, subject.getName(), field, current, value, reason,
                    Objects.toString(subject.getUpdatedAt()));
            }
            case "term_create" -> {
                SubjectPO subject = subjectDAO.findById(targetId)
                    .orElseThrow(() -> new DatiException(ErrorCode.SM_SUBJECT_NOT_FOUND, targetId));
                if (!permissionService.canSubject(targetId, Permission.EDIT)) {
                    throw new DatiException(ErrorCode.PERMISSION_DENIED);
                }
                String name = payload.path("name").asText("").trim();
                if (name.isEmpty()) {
                    yield null;
                }
                Map<String, Object> spec = new LinkedHashMap<>();
                spec.put("name", name);
                spec.put("description", payload.path("description").asText(""));
                spec.put("aliases", extractStringList(payload.path("aliases")));
                yield new Proposal(kind, targetId, subject.getName() + " / " + name, "create", "",
                    JsonUtils.toJson(spec), reason, "new");
            }
            case "term_delete" -> {
                var term = termDAO.findById(targetId)
                    .orElseThrow(() -> new DatiException(ErrorCode.SM_TERM_NOT_FOUND, targetId));
                if (!permissionService.canSubject(term.getSubjectId(), Permission.EDIT)) {
                    throw new DatiException(ErrorCode.PERMISSION_DENIED);
                }
                yield new Proposal(kind, targetId, term.getName(), "delete", term.getName(), "DELETE", reason,
                    Objects.toString(term.getUpdatedAt()));
            }
            case "relation_create" -> {
                SubjectPO subject = subjectDAO.findById(targetId)
                    .orElseThrow(() -> new DatiException(ErrorCode.SM_SUBJECT_NOT_FOUND, targetId));
                if (!permissionService.canSubject(targetId, Permission.EDIT)) {
                    throw new DatiException(ErrorCode.PERMISSION_DENIED);
                }
                String factTableId = payload.path("fact_table_id").asText("").trim();
                String factCol = payload.path("fact_column").asText("").trim();
                String dimTableId = payload.path("dimension_table_id").asText("").trim();
                String dimCol = payload.path("dimension_column").asText("").trim();
                if (factTableId.isEmpty() || factCol.isEmpty() || dimTableId.isEmpty() || dimCol.isEmpty()) {
                    yield null;
                }
                Map<String, Object> spec = new LinkedHashMap<>();
                spec.put("fact_table_id", factTableId);
                spec.put("fact_column", factCol);
                spec.put("dimension_table_id", dimTableId);
                spec.put("dimension_column", dimCol);
                spec.put("cardinality", payload.path("cardinality").asText("MANY_TO_ONE"));
                spec.put("description", payload.path("description").asText(""));
                yield new Proposal(kind, targetId, subject.getName() + " / " + factCol + " -> " + dimCol,
                    "create", "", JsonUtils.toJson(spec), reason, "new");
            }
            case "relation_delete" -> {
                TableRelationPO rel = tableRelationDAO.findById(targetId)
                    .orElseThrow(() -> new DatiException(ErrorCode.NOT_FOUND, targetId));
                if (!permissionService.canSubject(rel.getSubjectId(), Permission.EDIT)) {
                    throw new DatiException(ErrorCode.PERMISSION_DENIED);
                }
                String label = rel.getFactColumn() + " -> " + rel.getDimensionColumn();
                yield new Proposal(kind, targetId, label, "delete", label, "DELETE", reason,
                    Objects.toString(rel.getUpdatedAt()));
            }
            case "column_update" -> {
                ColumnInfoPO col = columnInfoDAO.findById(targetId)
                    .orElseThrow(() -> new DatiException(ErrorCode.DS_COLUMN_NOT_FOUND, targetId));
                TableInfoPO table = tableInfoDAO.findById(col.getTableId())
                    .orElseThrow(() -> new DatiException(ErrorCode.DS_TABLE_NOT_FOUND, col.getTableId()));
                permissionService.requireDataSource(table.getDataSourceId(), Permission.EDIT);
                String field = payload.path("field").asText("");
                String value = payload.path("value").asText("").trim();
                if ((!"description".equals(field) && !"aliases".equals(field)) || value.isEmpty()) {
                    yield null;
                }
                String current = "description".equals(field)
                    ? nullSafe(col.getDescription())
                    : col.getAliases() == null ? "" : String.join(",", col.getAliases());
                yield new Proposal(kind, targetId, table.getName() + "." + col.getName(), field, current, value,
                    reason, Objects.toString(col.getUpdatedAt()));
            }
            case "provider_create" -> {
                requireAdmin();
                String name = payload.path("name").asText("").trim();
                String baseUrl = payload.path("base_url").asText("").trim();
                if (name.isEmpty() || baseUrl.isEmpty()) {
                    yield null;
                }
                Map<String, Object> spec = new LinkedHashMap<>();
                spec.put("name", name);
                spec.put("base_url", baseUrl);
                spec.put("description", payload.path("description").asText(""));
                yield new Proposal(kind, "providers", name, "create", "", JsonUtils.toJson(spec), reason, "new");
            }
            case "provider_model_create" -> {
                requireAdmin();
                AssistantProviderPO provider = providerDAO.findById(targetId)
                    .filter(p -> !Boolean.TRUE.equals(p.getDeleted()))
                    .orElseThrow(() -> new DatiException(ErrorCode.NOT_FOUND, targetId));
                String modelName = payload.path("model_name").asText("").trim();
                if (modelName.isEmpty()) {
                    yield null;
                }
                Map<String, Object> spec = new LinkedHashMap<>();
                spec.put("model_name", modelName);
                spec.put("is_default", payload.path("is_default").asBoolean(false));
                yield new Proposal(kind, targetId, provider.getName() + " / " + modelName, "create", "",
                    JsonUtils.toJson(spec), reason, "new");
            }
            default -> ontologyProposals.propose(kind, targetId, payload, reason);
        };

        if (proposal == null) {
            return "{\"error\":\"missing or invalid required payload fields\"}";
        }
        proposals.add(proposal);
        return "{\"status\": \"proposal_created\", \"note\": \"the change is a draft until the user confirms it in the UI\"}";
    }

    public String applyProposal(Proposal proposal) {
        if (OntologyAssistantProposals.KINDS.contains(proposal.kind())) {
            return ontologyProposals.apply(proposal);
        }
        return switch (proposal.kind()) {
            case "subject_create" -> {
                JsonNode spec = JsonUtils.parseJson(proposal.proposedValue());
                String dsId = spec.path("datasource_id").asText("").trim();
                if (dsId.isEmpty()) {
                    throw new DatiException(ErrorCode.SM_ASSISTANT_INVALID_DRAFT, "datasource_id is required");
                }
                Subject subject = new Subject();
                subject.setName(spec.path("name").asText());
                subject.setDescription(spec.path("description").asText(""));
                subject.setDatasourceId(dsId);
                var user = RequestContext.getUser();
                if (user != null) {
                    subject.setCreatedBy(user.getId());
                    subject.setUpdatedBy(user.getId());
                }
                subjectService.createSubject(subject);
                yield "applied";
            }
            case "subject_update" -> {
                Subject patch = new Subject();
                patch.setAliases(null);
                if ("name".equals(proposal.field())) {
                    patch.setName(proposal.proposedValue());
                } else if ("description".equals(proposal.field())) {
                    patch.setDescription(proposal.proposedValue());
                } else {
                    throw new DatiException(ErrorCode.SM_ASSISTANT_INVALID_DRAFT, "unsupported subject field");
                }
                subjectService.updateSubject(proposal.targetId(), patch);
                yield "applied";
            }
            case "term_create" -> {
                JsonNode spec = JsonUtils.parseJson(proposal.proposedValue());
                Term term = new Term();
                term.setSubjectId(proposal.targetId());
                term.setName(spec.path("name").asText());
                term.setDescription(spec.path("description").asText(""));
                term.setAliases(extractStringList(spec.path("aliases")));
                termService.createTerm(term);
                yield "applied";
            }
            case "term_delete" -> {
                termService.deleteTerm(proposal.targetId());
                yield "applied";
            }
            case "relation_create" -> {
                JsonNode spec = JsonUtils.parseJson(proposal.proposedValue());
                TableRelation rel = new TableRelation();
                rel.setFactTableId(spec.path("fact_table_id").asText());
                rel.setFactColumn(spec.path("fact_column").asText());
                rel.setDimensionTableId(spec.path("dimension_table_id").asText());
                rel.setDimensionColumn(spec.path("dimension_column").asText());
                rel.setCardinality(spec.path("cardinality").asText("MANY_TO_ONE"));
                rel.setDescription(spec.path("description").asText(""));
                tableRelationService.createRelation(proposal.targetId(), rel);
                yield "applied";
            }
            case "relation_delete" -> {
                tableRelationService.deleteRelation(proposal.targetId());
                yield "applied";
            }
            case "column_update" -> {
                ColumnInfoPO col = columnInfoDAO.findById(proposal.targetId())
                    .orElseThrow(() -> new DatiException(ErrorCode.DS_COLUMN_NOT_FOUND, proposal.targetId()));
                TableInfoPO table = tableInfoDAO.findById(col.getTableId())
                    .orElseThrow(() -> new DatiException(ErrorCode.DS_TABLE_NOT_FOUND, col.getTableId()));
                ColumnInfo patch = new ColumnInfo();
                if ("description".equals(proposal.field())) {
                    patch.setDescription(proposal.proposedValue());
                } else if ("aliases".equals(proposal.field())) {
                    patch.setAliases(splitAliases(proposal.proposedValue()));
                } else {
                    throw new DatiException(ErrorCode.SM_ASSISTANT_INVALID_DRAFT, "unsupported column field");
                }
                columnService.updateColumn(table.getDataSourceId(), table.getId(), col.getId(), patch);
                yield "applied";
            }
            case "provider_create" -> {
                requireAdmin();
                JsonNode spec = JsonUtils.parseJson(proposal.proposedValue());
                AssistantProviderPO po = new AssistantProviderPO();
                po.setName(spec.path("name").asText());
                po.setBaseUrl(spec.path("base_url").asText());
                po.setDescription(spec.path("description").asText(""));
                po.setEnabled(true);
                po.setDeleted(false);
                providerDAO.save(po);
                yield "applied";
            }
            case "provider_model_create" -> {
                requireAdmin();
                AssistantProviderPO provider = providerDAO.findById(proposal.targetId())
                    .filter(p -> !Boolean.TRUE.equals(p.getDeleted()))
                    .orElseThrow(() -> new DatiException(ErrorCode.NOT_FOUND, proposal.targetId()));
                JsonNode spec = JsonUtils.parseJson(proposal.proposedValue());
                String modelName = spec.path("model_name").asText();
                boolean wantDefault = spec.path("is_default").asBoolean(false);
                boolean first = modelDAO.findByDeletedFalse().isEmpty();
                boolean setDefault = (wantDefault || first) && Boolean.TRUE.equals(provider.getEnabled());
                if (setDefault) {
                    for (AssistantModelPO existing : modelDAO.findByDeletedFalse()) {
                        if (Boolean.TRUE.equals(existing.getIsDefault())) {
                            existing.setIsDefault(false);
                            modelDAO.save(existing);
                        }
                    }
                }
                AssistantModelPO po = new AssistantModelPO();
                po.setProviderId(provider.getId());
                po.setModelName(modelName);
                po.setEnabled(true);
                po.setChatCapable(true);
                po.setIsDefault(setDefault);
                po.setDeleted(false);
                modelDAO.save(po);
                yield "applied";
            }
            default -> throw new DatiException(ErrorCode.SM_ASSISTANT_INVALID_DRAFT, "unsupported kind " + proposal.kind());
        };
    }

    public List<Map<String, Object>> toolSchemas() {
        List<Map<String, Object>> list = new ArrayList<>();
        list.add(tool("list_datasources", "List data sources the current user can view",
            Map.of("type", "object", "properties", Map.of())));
        list.add(tool("list_tables", "List tables in a subject or data source (provide subject_id or datasource_id)",
            Map.of("type", "object", "properties", Map.of(
                "subject_id", Map.of("type", "string"),
                "datasource_id", Map.of("type", "string"),
                "keyword", Map.of("type", "string")))));
        list.add(tool("inspect_table_schema", "Inspect a table's columns, primary/unique keys, comments, and foreign keys",
            Map.of("type", "object", "properties", Map.of("table_id", Map.of("type", "string")),
                "required", List.of("table_id"))));
        list.add(tool("list_table_relations", "List configured table join relations in a subject",
            Map.of("type", "object", "properties", Map.of("subject_id", Map.of("type", "string")),
                "required", List.of("subject_id"))));
        list.add(tool("list_ontology", "Read draft concepts, typed relations and metric concept tags in a subject",
            Map.of("type", "object", "properties", Map.of("subject_id", Map.of("type", "string")),
                "required", List.of("subject_id"))));
        list.add(tool("list_model_providers", "Admin only: list configured AI model providers and their child models",
            Map.of("type", "object", "properties", Map.of())));
        list.add(tool("propose_platform_action",
            "Draft a platform configuration action for user confirmation; never writes directly. "
                + "Kinds: subject_create (target_id=datasource_id, payload={name,description}), "
                + "subject_update (target_id=subject_id, payload={field:name|description,value}), "
                + "term_create (target_id=subject_id, payload={name,description,aliases}), "
                + "term_delete (target_id=term_id), "
                + "relation_create (target_id=subject_id, payload={fact_table_id,fact_column,dimension_table_id,dimension_column,cardinality,description}), "
                + "relation_delete (target_id=relation_id), "
                + "concept_create (target_id=subject_id) and concept_update (target_id=concept_id), "
                + "payload={code,name,definition,synonyms,table_id,primary_key_column,display_column}; "
                + "concept_relation_create (target_id=subject_id) and concept_relation_update (target_id=concept_relation_id), "
                + "payload={from_concept_id,to_concept_id,name,cardinality,definition,table_relation_id}; "
                + "concept_delete and concept_relation_delete (target_id=object ID), "
                + "column_update (target_id=column_id, payload={field:description|aliases,value}), "
                + "provider_create (admin, target_id='providers', payload={name,base_url,description}; never pass API keys), "
                + "provider_model_create (admin, target_id=provider_id, payload={model_name,is_default}).",
            Map.of("type", "object", "properties", Map.of(
                "kind", Map.of("type", "string", "enum", java.util.stream.Stream
                    .concat(PLATFORM_PROPOSAL_KINDS.stream(), OntologyAssistantProposals.KINDS.stream()).sorted().toList()),
                "target_id", Map.of("type", "string"),
                "payload", Map.of("type", "object"),
                "reason", Map.of("type", "string", "description", "why this change, shown to the user")),
                "required", List.of("kind", "target_id", "reason"))));
        return list;
    }

    private Map<String, Object> tool(String name, String description, Map<String, Object> schema) {
        Map<String, Object> function = new LinkedHashMap<>();
        function.put("name", name);
        function.put("description", description);
        function.put("parameters", schema);
        return Map.of("type", "function", "function", function);
    }

    private void requireAdmin() {
        var user = RequestContext.getUser();
        if (user == null || !permissionService.isAdmin(user.getName())) {
            throw new DatiException(ErrorCode.PERMISSION_DENIED);
        }
    }

    private List<String> extractStringList(JsonNode node) {
        List<String> result = new ArrayList<>();
        if (node != null && node.isArray()) {
            for (JsonNode item : node) {
                String text = item.asText("").trim();
                if (!text.isEmpty() && !result.contains(text)) {
                    result.add(text);
                }
            }
        } else if (node != null && node.isTextual()) {
            return splitAliases(node.asText(""));
        }
        return result;
    }

    private List<String> splitAliases(String value) {
        List<String> result = new ArrayList<>();
        for (String part : value.split(",")) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty() && !result.contains(trimmed)) {
                result.add(trimmed);
            }
        }
        return result;
    }

    private String nullSafe(String value) {
        return value == null ? "" : value;
    }
}
