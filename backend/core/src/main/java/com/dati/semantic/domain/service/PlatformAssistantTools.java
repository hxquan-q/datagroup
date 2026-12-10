package com.dati.semantic.domain.service;

import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.JsonUtils;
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
import com.dati.semantic.domain.service.AssistantChatService.Proposal;
import com.dati.semantic.repository.dao.AssistantModelDAO;
import com.dati.semantic.repository.dao.AssistantProviderDAO;
import com.dati.semantic.repository.dao.SubjectTableDAO;
import com.dati.semantic.repository.dao.TableRelationDAO;
import com.dati.semantic.repository.po.AssistantModelPO;
import com.dati.semantic.repository.po.AssistantProviderPO;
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
import java.util.Set;

/**
 * Tools only the Platform Assistant is offered: read-only inspection of the platform, and
 * propose_platform_action, which drafts a change from {@link AssistantProposalRegistry} for the user to confirm.
 * Its description lists only the kinds; describe_platform_action gives the target and payload of one kind.
 */
@Service
public class PlatformAssistantTools {

    private static final int MAX_TABLES = 50;

    private final DataSourceDAO dataSourceDAO;
    private final TableInfoDAO tableInfoDAO;
    private final ColumnInfoDAO columnInfoDAO;
    private final TableForeignKeyDAO tableForeignKeyDAO;
    private final SubjectTableDAO subjectTableDAO;
    private final TableRelationDAO tableRelationDAO;
    private final AssistantProviderDAO providerDAO;
    private final AssistantModelDAO modelDAO;
    private final PermissionService permissionService;
    private final OntologyGraphService ontologyGraph;
    private final DatasourceAssistantProposals datasources;
    private final McpAssistantProposals mcpServices;
    private final AssistantProposalRegistry registry;

    public PlatformAssistantTools(
            DataSourceDAO dataSourceDAO, TableInfoDAO tableInfoDAO,
            ColumnInfoDAO columnInfoDAO, TableForeignKeyDAO tableForeignKeyDAO,
            SubjectTableDAO subjectTableDAO, TableRelationDAO tableRelationDAO,
            AssistantProviderDAO providerDAO, AssistantModelDAO modelDAO,
            PermissionService permissionService, OntologyGraphService ontologyGraph,
            DatasourceAssistantProposals datasources, McpAssistantProposals mcpServices,
            AssistantProposalRegistry registry) {
        this.dataSourceDAO = dataSourceDAO;
        this.tableInfoDAO = tableInfoDAO;
        this.columnInfoDAO = columnInfoDAO;
        this.tableForeignKeyDAO = tableForeignKeyDAO;
        this.subjectTableDAO = subjectTableDAO;
        this.tableRelationDAO = tableRelationDAO;
        this.providerDAO = providerDAO;
        this.modelDAO = modelDAO;
        this.permissionService = permissionService;
        this.ontologyGraph = ontologyGraph;
        this.datasources = datasources;
        this.mcpServices = mcpServices;
        this.registry = registry;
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

    /** Tables of one schema in the data source's live database; the default schema when none is given. */
    public String listRemoteTables(String datasourceId, String schema, String keyword) {
        if (datasourceId.isBlank()) return "{\"error\":\"datasource_id is required\"}";
        List<String> schemas = datasources.remoteSchemas(datasourceId);
        String listed = schema.isBlank()
            ? dataSourceDAO.findById(datasourceId).map(DataSourcePO::getDefaultSchema).orElse("")
            : schema;
        String kw = keyword.trim().toLowerCase(Locale.ROOT);
        List<Map<String, Object>> rows = new ArrayList<>();
        boolean truncated = false;
        for (var table : datasources.remoteTables(datasourceId, listed)) {
            if (!kw.isEmpty() && !(table.name() + " " + table.comment()).toLowerCase(Locale.ROOT).contains(kw)) {
                continue;
            }
            if (rows.size() >= MAX_TABLES) {
                truncated = true;
                break;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("name", table.name());
            row.put("comment", table.comment());
            row.put("imported", table.imported());
            rows.add(row);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("datasource_id", datasourceId);
        result.put("schema", listed);
        result.put("schemas", schemas);
        result.put("tables", rows);
        result.put("truncated", truncated);
        return JsonUtils.toJson(result);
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

    public String listMcpServices(String keyword) {
        return JsonUtils.toJson(mcpServices.listServices(keyword));
    }

    public String inspectMcpService(String serviceId) {
        if (serviceId.isBlank()) {
            return "{\"error\":\"service_id is required\"}";
        }
        return JsonUtils.toJson(mcpServices.inspectService(serviceId));
    }

    /** The target_id and payload a propose_platform_action kind takes. */
    public String describePlatformAction(String kind) {
        return JsonUtils.toJson(Map.of("kind", kind, "usage", registry.describe(kind)));
    }

    public String proposePlatformAction(JsonNode args, List<Proposal> proposals) {
        proposals.add(registry.propose(args.path("kind").asText(""), args.path("target_id").asText(""),
            args.path("payload"), args.path("reason").asText("")));
        return "{\"status\": \"proposal_created\", \"note\": \"the change is a draft until the user confirms it in the UI\"}";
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
        list.add(tool("list_remote_tables", "List tables in a data source's live database and whether each is "
                + "imported; schema defaults to the data source's default schema",
            Map.of("type", "object", "properties", Map.of(
                "datasource_id", Map.of("type", "string"),
                "schema", Map.of("type", "string"),
                "keyword", Map.of("type", "string")),
                "required", List.of("datasource_id"))));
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
        list.add(tool("list_mcp_services", "List MCP services the current user can view, with status, active "
                + "version and the number of enabled tools",
            Map.of("type", "object", "properties", Map.of("keyword", Map.of("type", "string")))));
        list.add(tool("inspect_mcp_service", "Inspect an MCP service: endpoint, data scope, prebuilt tools, "
                + "unpublished changes and the publish check (blockers stop publishing)",
            Map.of("type", "object", "properties", Map.of("service_id", Map.of("type", "string")),
                "required", List.of("service_id"))));
        list.add(tool("describe_platform_action", "Show the target_id and payload a propose_platform_action kind takes",
            Map.of("type", "object", "properties", Map.of("kind", Map.of("type", "string")),
                "required", List.of("kind"))));
        list.add(tool("propose_platform_action",
            "Draft a platform change for the user to confirm in the UI; never writes directly. When unsure of a "
                + "kind's target_id or payload, call describe_platform_action first.",
            Map.of("type", "object", "properties", Map.of(
                "kind", Map.of("type", "string", "enum", registry.kinds()),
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

    private String nullSafe(String value) {
        return value == null ? "" : value;
    }
}
