package com.dati.mcp.domain.model;

import com.dati.semantic.domain.model.FirstPassDedup;
import com.dati.base.pojo.BaseResource;
import com.dati.common.JsonUtils;
import com.dati.semantic.domain.model.MetricDimension;
import com.dati.semantic.domain.model.MetricParameter;
import com.dati.semantic.domain.model.OntologyGraph;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.List;
import java.util.Objects;

@EqualsAndHashCode(callSuper = true)
@Data
public class McpServiceSnapshot extends BaseResource {

    private String serviceId;

    private Integer versionNumber;

    private String releaseNote;

    /** How this version differs from the version it replaced; null for versions recorded before summaries existed. */
    private McpServiceReleaseSummary changeSummary;

    private SnapshotContent content;

    /**
     * 快照内容 = 纯业务字段（配置快照）。
     * 不含 id / 审计字段（created_by 等）：它们属于运行时数据，对回滚恢复、diff 比较、版本展示均无意义，
     * 且携带 id 会导致「先删后存」恢复时对同事务已删除行执行 UPDATE（历史 BUG-20260801-001）。
     * 子实体以 Draft 类型承载，序列化/反序列化边界由类型系统强制。
     */
    @Data
    public static class SnapshotContent {
        private ServiceInfo serviceInfo;
        private List<DataScopeDraft> dataScopes;
        private List<PrebuiltToolDraft> prebuiltTools;
        private List<CustomToolDraft> customTools;
        private List<PromptDraft> prompts;
        private List<MetricDraft> metrics;
        private List<TableRelationDraft> relations;
        private OntologyGraph ontology = OntologyGraph.EMPTY;

        public OntologyGraph getOntology() {
            return ontology == null ? OntologyGraph.EMPTY : ontology;
        }
    }

    @Data
    public static class ServiceInfo {
        /** 服务 id（= serviceId），快照自包含标识 */
        private String id;
        private String name;
        private String description;
        private String code;
    }

    /**
     * 快照数据范围（仅业务字段）。
     * {@code @JsonIgnoreProperties(ignoreUnknown = true)}：兼容历史快照 JSON
     * （早期格式含 id / 审计字段，反序列化时静默忽略）。
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record DataScopeDraft(String serviceId, McpDataScopeType scopeType, String referenceId,
                                 McpDataScopeAccessMode accessMode, List<String> allowedSchemas,
                                 List<McpResolvedTable> resolvedTables) {

        /** Constructor for snapshots without resolved table metadata. */
        public DataScopeDraft(String serviceId, McpDataScopeType scopeType, String referenceId,
                              McpDataScopeAccessMode accessMode, List<String> allowedSchemas) {
            this(serviceId, scopeType, referenceId, accessMode, allowedSchemas, List.of());
        }

        /** Backward-compatible constructor for legacy snapshots/tests. */
        public DataScopeDraft(String serviceId, McpDataScopeType scopeType, String referenceId) {
            this(serviceId, scopeType, referenceId,
                    McpDataScopeAccessMode.IMPORTED_TABLES, List.of(), List.of());
        }

        public DataScopeDraft {
            accessMode = accessMode != null ? accessMode : McpDataScopeAccessMode.IMPORTED_TABLES;
            allowedSchemas = allowedSchemas == null ? List.of()
                    : allowedSchemas.stream().filter(Objects::nonNull).toList();
            resolvedTables = resolvedTables == null ? List.of()
                    : resolvedTables.stream().filter(Objects::nonNull).toList();
        }

        public DataScopeDraft withResolvedTables(List<McpResolvedTable> tables) {
            return new DataScopeDraft(serviceId, scopeType, referenceId, accessMode, allowedSchemas, tables);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PrebuiltToolDraft(String serviceId, McpToolType toolType, boolean enabled, ToolConfig config) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CustomToolDraft(String serviceId, String name, McpToolType toolType, String title,
                                  String description, boolean enabled, ToolConfig config) {
    }


    /**
     * Executable metric definition frozen into a published service snapshot.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record MetricDraft(String metricId, String subjectId, String dataSourceId, String code,
                              String name, String description, List<String> aliases, String owner,
                              String grain, String timeField, String timeZone,
                              List<String> allowedDimensions, List<MetricDimension> dimensionMappings,
                              String measureExpression, String numeratorExpression, String denominatorExpression,
                              String permissionDimension, String factSchema, String factTableName,
                              String sqlTemplate,
                              List<MetricParameter> parameters, Integer timeout, Integer maxRows,
                              Integer revision, FirstPassDedup firstPassDedup) {
        public MetricDraft(String metricId, String subjectId, String dataSourceId, String code,
                           String name, String description, List<String> aliases, String owner,
                           String grain, String timeField, String timeZone,
                           List<String> allowedDimensions, List<MetricDimension> dimensionMappings,
                           String measureExpression, String numeratorExpression, String denominatorExpression,
                           String permissionDimension, String factSchema, String factTableName, String sqlTemplate,
                           List<MetricParameter> parameters, Integer timeout, Integer maxRows, Integer revision) {
            this(metricId, subjectId, dataSourceId, code, name, description, aliases, owner, grain, timeField,
                timeZone, allowedDimensions, dimensionMappings, measureExpression, numeratorExpression,
                denominatorExpression, permissionDimension, factSchema, factTableName, sqlTemplate,
                parameters, timeout, maxRows, revision, null);
        }
        /** Structured-metric constructor without ratio/permission fields. */
        public MetricDraft(String metricId, String subjectId, String dataSourceId, String code,
                           String name, String description, List<String> aliases, String owner,
                           String grain, String timeField, String timeZone,
                           List<String> allowedDimensions, List<MetricDimension> dimensionMappings,
                           String measureExpression, String factSchema, String factTableName,
                           String sqlTemplate,
                           List<MetricParameter> parameters, Integer timeout, Integer maxRows,
                           Integer revision) {
            this(metricId, subjectId, dataSourceId, code, name, description, aliases, owner,
                grain, timeField, timeZone, allowedDimensions, dimensionMappings, measureExpression,
                null, null, null, factSchema, factTableName, sqlTemplate, parameters, timeout, maxRows, revision);
        }

        public MetricDraft(String metricId, String subjectId, String dataSourceId, String code,
                           String name, String description, List<String> aliases, String owner,
                           String grain, String timeField, String timeZone,
                           List<String> allowedDimensions, String sqlTemplate,
                           List<MetricParameter> parameters, Integer timeout, Integer maxRows,
                           Integer revision) {
            this(metricId, subjectId, dataSourceId, code, name, description, aliases, owner,
                grain, timeField, timeZone, allowedDimensions, List.of(), null, null, null, null, null,
                null, sqlTemplate, parameters, timeout, maxRows, revision);
        }

        public MetricDraft {
            aliases = aliases == null ? List.of() : aliases.stream().filter(Objects::nonNull).toList();
            allowedDimensions = allowedDimensions == null ? List.of() : allowedDimensions.stream().filter(Objects::nonNull).toList();
            dimensionMappings = dimensionMappings == null ? List.of() : dimensionMappings.stream().filter(Objects::nonNull).toList();
            parameters = parameters == null ? List.of() : parameters.stream().filter(Objects::nonNull).toList();
            timeout = timeout == null ? 30 : timeout;
            maxRows = maxRows == null ? 1000 : maxRows;
            revision = revision == null ? 1 : revision;
        }
    }

    /**
     * Confirmed subject table relation frozen into a published service snapshot.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TableRelationDraft(String subjectId, String factTableId, String factDataSourceId,
                                     String factSchema, String factTableName, String factColumn,
                                     String dimensionTableId, String dimensionDataSourceId,
                                     String dimensionSchema, String dimensionTableName, String dimensionColumn,
                                     String cardinality, String owner, Integer revision,
                                     String tableRelationId, Boolean factKeyUnique, Boolean dimensionKeyUnique) {
        public TableRelationDraft(String subjectId, String factTableId, String factDataSourceId,
                                  String factSchema, String factTableName, String factColumn,
                                  String dimensionTableId, String dimensionDataSourceId,
                                  String dimensionSchema, String dimensionTableName, String dimensionColumn,
                                  String cardinality, String owner, Integer revision) {
            this(subjectId, factTableId, factDataSourceId, factSchema, factTableName, factColumn,
                dimensionTableId, dimensionDataSourceId, dimensionSchema, dimensionTableName, dimensionColumn,
                cardinality, owner, revision, null, false, false);
        }

        public String pathEvidence() {
            return JsonUtils.toJson(new Object[]{"relation", subjectId, tableRelationId,
                factTableId, factDataSourceId, factSchema, factTableName, factColumn, factKeyUnique,
                dimensionTableId, dimensionDataSourceId, dimensionSchema, dimensionTableName, dimensionColumn,
                dimensionKeyUnique, cardinality, revision});
        }

        public TableRelationDraft {
            factKeyUnique = Boolean.TRUE.equals(factKeyUnique);
            dimensionKeyUnique = Boolean.TRUE.equals(dimensionKeyUnique);
            if (cardinality == null && tableRelationId == null) cardinality = "MANY_TO_ONE";
            revision = revision == null ? 1 : revision;
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PromptDraft(String serviceId, String name, String description, boolean enabled,
                              String content, List<PromptParameter> parameters) {
    }

}
