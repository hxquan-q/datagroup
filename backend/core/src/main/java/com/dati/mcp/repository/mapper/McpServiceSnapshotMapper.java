package com.dati.mcp.repository.mapper;

import com.dati.base.MapperUtils;
import com.dati.common.JsonUtils;
import com.dati.mcp.domain.model.McpCustomTool;
import com.dati.mcp.domain.model.McpPrebuiltToolConfig;
import com.dati.mcp.domain.model.McpPrompt;
import com.dati.mcp.domain.model.McpServiceDataScope;
import com.dati.mcp.domain.model.McpServiceReleaseSummary;
import com.dati.mcp.domain.model.McpServiceSnapshot;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.model.ToolConfig;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.datasource.repository.po.ColumnInfoPO;
import com.dati.semantic.domain.model.Metric;
import com.dati.semantic.repository.po.TableRelationPO;
import com.dati.mcp.repository.po.McpServiceSnapshotPO;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

public class McpServiceSnapshotMapper {

    public static McpServiceSnapshotPO toPO(McpServiceSnapshot snapshot) {
        McpServiceSnapshotPO po = new McpServiceSnapshotPO();
        MapperUtils.copyBaseInfo(snapshot, po);
        po.setServiceId(snapshot.getServiceId());
        po.setVersionNumber(snapshot.getVersionNumber());
        po.setReleaseNote(snapshot.getReleaseNote());
        if (snapshot.getChangeSummary() != null) {
            po.setChangeSummary(JsonUtils.toJson(snapshot.getChangeSummary()));
        }
        if (snapshot.getContent() != null) {
            po.setSnapshotContent(JsonUtils.toJson(snapshot.getContent()));
        }
        return po;
    }

    public static McpServiceSnapshot toModel(McpServiceSnapshotPO po) {
        McpServiceSnapshot snapshot = new McpServiceSnapshot();
        MapperUtils.copyBaseInfo(po, snapshot);
        snapshot.setServiceId(po.getServiceId());
        snapshot.setVersionNumber(po.getVersionNumber());
        snapshot.setReleaseNote(po.getReleaseNote());
        if (po.getChangeSummary() != null && !po.getChangeSummary().isBlank()) {
            snapshot.setChangeSummary(JsonUtils.fromJson(po.getChangeSummary(), McpServiceReleaseSummary.class));
        }
        if (po.getSnapshotContent() != null) {
            snapshot.setContent(parseContent(po.getSnapshotContent()));
        }
        return snapshot;
    }

    /**
     * 手动反序列化快照内容为 Draft（纯业务字段）类型。
     * <p>config 根据 {@code tool_type} 显式路由到具体 {@link ToolConfig} 实现类
     * （不依赖 {@code @JsonTypeInfo}，避免污染其他反序列化路径）。
     * Draft 上的 {@code @JsonIgnoreProperties(ignoreUnknown = true)} 兼容历史快照
     * （早期格式含 id / 审计字段，反序列化时静默忽略）。</p>
     */
    private static McpServiceSnapshot.SnapshotContent parseContent(String json) {
        ObjectNode root = (ObjectNode) JsonUtils.parseJson(json);
        McpServiceSnapshot.SnapshotContent content = new McpServiceSnapshot.SnapshotContent();

        // service_info — simple POJO
        if (root.has("service_info")) {
            content.setServiceInfo(JsonUtils.fromJson(
                root.get("service_info").toString(), McpServiceSnapshot.ServiceInfo.class));
        }

        // data_scopes — Draft record（ignoreUnknown 忽略旧格式的 id/审计字段）
        if (root.has("data_scopes")) {
            List<McpServiceSnapshot.DataScopeDraft> scopes = new ArrayList<>();
            for (JsonNode n : root.get("data_scopes")) {
                scopes.add(JsonUtils.fromJson(n.toString(), McpServiceSnapshot.DataScopeDraft.class));
            }
            content.setDataScopes(scopes);
        }

        // prebuilt_tools — config 根据 tool_type 显式反序列化
        if (root.has("prebuilt_tools")) {
            List<McpServiceSnapshot.PrebuiltToolDraft> tools = new ArrayList<>();
            for (JsonNode n : root.get("prebuilt_tools")) {
                tools.add(buildPrebuiltTool((ObjectNode) n));
            }
            content.setPrebuiltTools(tools);
        }

        // custom_tools — 同上
        if (root.has("custom_tools")) {
            List<McpServiceSnapshot.CustomToolDraft> tools = new ArrayList<>();
            for (JsonNode n : root.get("custom_tools")) {
                tools.add(buildCustomTool((ObjectNode) n));
            }
            content.setCustomTools(tools);
        }

        // metrics — Draft record
        if (root.has("metrics")) {
            List<McpServiceSnapshot.MetricDraft> metrics = new ArrayList<>();
            for (JsonNode n : root.get("metrics")) {
                metrics.add(JsonUtils.fromJson(n.toString(), McpServiceSnapshot.MetricDraft.class));
            }
            content.setMetrics(metrics);
        }

        // relations — Draft record
        if (root.has("relations")) {
            List<McpServiceSnapshot.TableRelationDraft> relations = new ArrayList<>();
            for (JsonNode n : root.get("relations")) {
                relations.add(JsonUtils.fromJson(n.toString(), McpServiceSnapshot.TableRelationDraft.class));
            }
            content.setRelations(relations);
        }

        // prompts — Draft record
        if (root.hasNonNull("ontology")) {
            content.setOntology(JsonUtils.fromJson(root.get("ontology").toString(),
                com.dati.semantic.domain.model.OntologyGraph.class));
        }

        if (root.has("prompts")) {
            List<McpServiceSnapshot.PromptDraft> prompts = new ArrayList<>();
            for (JsonNode n : root.get("prompts")) {
                prompts.add(JsonUtils.fromJson(n.toString(), McpServiceSnapshot.PromptDraft.class));
            }
            content.setPrompts(prompts);
        }

        return content;
    }

    private static McpServiceSnapshot.PrebuiltToolDraft buildPrebuiltTool(ObjectNode node) {
        McpToolType toolType = node.has("tool_type") && !node.get("tool_type").isNull()
                ? McpToolType.valueOf(node.get("tool_type").asText()) : null;
        boolean enabled = node.has("enabled") && !node.get("enabled").isNull()
                && node.get("enabled").asBoolean();
        ToolConfig config = null;
        if (node.has("config") && !node.get("config").isNull() && toolType != null) {
            config = deserializeConfig(node.get("config").toString(), toolType);
        }
        return new McpServiceSnapshot.PrebuiltToolDraft(
                textOrNull(node, "service_id"), toolType, enabled, config);
    }

    private static McpServiceSnapshot.CustomToolDraft buildCustomTool(ObjectNode node) {
        McpToolType toolType = node.has("tool_type") && !node.get("tool_type").isNull()
                ? McpToolType.valueOf(node.get("tool_type").asText()) : null;
        ToolConfig config = null;
        if (node.has("config") && !node.get("config").isNull() && toolType != null) {
            config = deserializeConfig(node.get("config").toString(), toolType);
        }
        return new McpServiceSnapshot.CustomToolDraft(
                textOrNull(node, "service_id"),
                textOrNull(node, "name"),
                toolType,
                textOrNull(node, "title"),
                textOrNull(node, "description"),
                node.has("enabled") && !node.get("enabled").isNull() && node.get("enabled").asBoolean(),
                config);
    }

    private static String textOrNull(ObjectNode node, String field) {
        return node.has(field) && !node.get(field).isNull() ? node.get(field).asText() : null;
    }

    /** 根据已知的 {@link McpToolType} 选择正确的 {@link ToolConfig} 实现类反序列化。 */
    private static ToolConfig deserializeConfig(String configJson, McpToolType type) {
        return switch (type) {
            case SEARCH_METADATA -> JsonUtils.fromJson(configJson, ToolConfig.SearchMetadataConfig.class);
            case GET_TABLE_INFO  -> JsonUtils.fromJson(configJson, ToolConfig.GetTableInfoConfig.class);
            case LIST_TABLES     -> JsonUtils.fromJson(configJson, ToolConfig.ListTablesConfig.class);
            case SEARCH_SEMANTICS -> JsonUtils.fromJson(configJson, ToolConfig.SearchSemanticsConfig.class);
            case QUERY_METRIC, INSPECT_METRIC, GET_SAMPLE_DATA, SEARCH_OBJECTS ->
                JsonUtils.fromJson(configJson, ToolConfig.QueryMetricConfig.class);
            case EXECUTE_SQL, EXECUTE_QUERY_BATCH -> JsonUtils.fromJson(configJson, ToolConfig.ExecuteSqlConfig.class);
            case REPORT_QUERY_SESSION -> JsonUtils.fromJson(configJson, ToolConfig.ReportQuerySessionConfig.class);
            case UPDATE_TABLE_INFO, UPDATE_COLUMN_INFO, UPSERT_TERM -> JsonUtils.fromJson(configJson, ToolConfig.UpdateMetadataConfig.class);
            case PARAMETERIZED_SQL -> JsonUtils.fromJson(configJson, ToolConfig.ParamSqlConfig.class);
        };
    }

    // ── Draft → Model（回滚恢复草稿用；Draft 无 id，重建即 INSERT，天然避免 stale-update）──

    public static McpServiceDataScope toDataScope(McpServiceSnapshot.DataScopeDraft draft) {
        McpServiceDataScope scope = new McpServiceDataScope();
        scope.setServiceId(draft.serviceId());
        scope.setScopeType(draft.scopeType());
        scope.setReferenceId(draft.referenceId());
        scope.setAccessMode(draft.accessMode());
        scope.setAllowedSchemas(new ArrayList<>(draft.allowedSchemas()));
        scope.setResolvedTables(new ArrayList<>(draft.resolvedTables()));
        return scope;
    }

    public static McpPrebuiltToolConfig toPrebuiltTool(McpServiceSnapshot.PrebuiltToolDraft draft) {
        McpPrebuiltToolConfig tool = new McpPrebuiltToolConfig();
        tool.setServiceId(draft.serviceId());
        tool.setToolType(draft.toolType());
        tool.setEnabled(draft.enabled());
        tool.setConfig(draft.config());
        return tool;
    }

    public static McpCustomTool toCustomTool(McpServiceSnapshot.CustomToolDraft draft) {
        McpCustomTool tool = new McpCustomTool();
        tool.setServiceId(draft.serviceId());
        tool.setName(draft.name());
        tool.setToolType(draft.toolType());
        tool.setTitle(draft.title());
        tool.setDescription(draft.description());
        tool.setEnabled(draft.enabled());
        tool.setConfig(draft.config());
        return tool;
    }

    public static McpPrompt toPrompt(McpServiceSnapshot.PromptDraft draft) {
        McpPrompt prompt = new McpPrompt();
        prompt.setServiceId(draft.serviceId());
        prompt.setName(draft.name());
        prompt.setDescription(draft.description());
        prompt.setEnabled(draft.enabled());
        prompt.setContent(draft.content());
        prompt.setParameters(draft.parameters());
        return prompt;
    }

    // ── Model → Draft（发布打包用；仅业务字段入快照）──


    public static McpServiceSnapshot.MetricDraft toMetricDraft(Metric metric) {
        return new McpServiceSnapshot.MetricDraft(
                metric.getId(), metric.getSubjectId(), metric.getDataSourceId(), metric.getCode(),
                metric.getName(), metric.getDescription(), metric.getAliases(), metric.getOwner(),
                metric.getGrain(), metric.getTimeField(), metric.getTimeZone(),
                metric.getAllowedDimensions(), metric.getDimensionMappings(), metric.getMeasureExpression(),
                metric.getNumeratorExpression(), metric.getDenominatorExpression(), metric.getPermissionDimension(),
                metric.getFactSchema(), metric.getFactTableName(), metric.getSqlTemplate(), metric.getParameters(),
                metric.getTimeout(), metric.getMaxRows(), metric.getRevision(), metric.getFirstPassDedup());
    }

    public static Map<String, String> singlePrimaryKeys(List<ColumnInfoPO> columns) {
        return columns.stream().filter(ColumnInfoPO::isPrimaryKey)
            .collect(Collectors.groupingBy(ColumnInfoPO::getTableId)).entrySet().stream()
            .filter(entry -> entry.getValue().size() == 1)
            .collect(Collectors.toMap(Map.Entry::getKey, entry -> entry.getValue().getFirst().getName()));
    }

    public static McpServiceSnapshot.TableRelationDraft toTableRelationDraft(
            TableRelationPO relation, TableInfoPO factTable, TableInfoPO dimensionTable, Map<String, String> singleKeys) {
        return new McpServiceSnapshot.TableRelationDraft(
                relation.getSubjectId(), relation.getFactTableId(), factTable.getDataSourceId(),
                factTable.getSchema(), factTable.getName(), relation.getFactColumn(),
                relation.getDimensionTableId(), dimensionTable.getDataSourceId(),
                dimensionTable.getSchema(), dimensionTable.getName(), relation.getDimensionColumn(),
                relation.getCardinality(), relation.getOwner(), relation.getRevision(), relation.getId(),
                relation.getFactColumn().equals(singleKeys.get(factTable.getId())),
                relation.getDimensionColumn().equals(singleKeys.get(dimensionTable.getId())));
    }

    public static McpServiceSnapshot.DataScopeDraft toDataScopeDraft(McpServiceDataScope scope) {
        return new McpServiceSnapshot.DataScopeDraft(scope.getServiceId(), scope.getScopeType(),
                scope.getReferenceId(), scope.getAccessMode(), scope.getAllowedSchemas(), scope.getResolvedTables());
    }

    public static McpServiceSnapshot.PrebuiltToolDraft toPrebuiltToolDraft(McpPrebuiltToolConfig tool) {
        return new McpServiceSnapshot.PrebuiltToolDraft(
                tool.getServiceId(), tool.getToolType(), tool.isEnabled(), tool.getConfig());
    }

    public static McpServiceSnapshot.CustomToolDraft toCustomToolDraft(McpCustomTool tool) {
        return new McpServiceSnapshot.CustomToolDraft(
                tool.getServiceId(), tool.getName(), tool.getToolType(), tool.getTitle(),
                tool.getDescription(), tool.isEnabled(), tool.getConfig());
    }

    public static McpServiceSnapshot.PromptDraft toPromptDraft(McpPrompt prompt) {
        return new McpServiceSnapshot.PromptDraft(
                prompt.getServiceId(), prompt.getName(), prompt.getDescription(), prompt.isEnabled(),
                prompt.getContent(), prompt.getParameters());
    }

}
