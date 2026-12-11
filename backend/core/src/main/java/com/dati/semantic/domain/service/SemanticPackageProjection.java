package com.dati.semantic.domain.service;

import com.dati.common.JsonUtils;
import com.dati.datasource.repository.po.ColumnInfoPO;
import com.dati.datasource.repository.po.ColumnValuePO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.model.ToolConfig;
import com.dati.mcp.repository.mapper.McpCustomToolMapper;
import com.dati.mcp.repository.mapper.McpPrebuiltToolConfigMapper;
import com.dati.mcp.repository.mapper.McpPromptMapper;
import com.dati.mcp.repository.po.McpCustomToolPO;
import com.dati.mcp.repository.po.McpPrebuiltToolConfigPO;
import com.dati.mcp.repository.po.McpPromptPO;
import com.dati.mcp.repository.po.McpServiceDataScopePO;
import com.dati.semantic.domain.model.SemanticPackage.ColumnEntry;
import com.dati.semantic.domain.model.SemanticPackage.ColumnRef;
import com.dati.semantic.domain.model.SemanticPackage.ConceptEntry;
import com.dati.semantic.domain.model.SemanticPackage.ConceptRelationEntry;
import com.dati.semantic.domain.model.SemanticPackage.CustomToolConfig;
import com.dati.semantic.domain.model.SemanticPackage.CustomToolEntry;
import com.dati.semantic.domain.model.SemanticPackage.JoinRef;
import com.dati.semantic.domain.model.SemanticPackage.MetricEntry;
import com.dati.semantic.domain.model.SemanticPackage.PrebuiltToolEntry;
import com.dati.semantic.domain.model.SemanticPackage.PromptEntry;
import com.dati.semantic.domain.model.SemanticPackage.RelationEntry;
import com.dati.semantic.domain.model.SemanticPackage.ScopeEntry;
import com.dati.semantic.domain.model.SemanticPackage.SubjectEntry;
import com.dati.semantic.domain.model.SemanticPackage.TableEntry;
import com.dati.semantic.domain.model.SemanticPackage.TableRef;
import com.dati.semantic.domain.model.SemanticPackage.TermEntry;
import com.dati.semantic.domain.model.SemanticPackage.TermLink;
import com.dati.semantic.domain.model.SemanticPackage.ValidationCaseEntry;
import com.dati.semantic.domain.model.SemanticPackage.ValueEntry;
import com.dati.semantic.repository.po.ConceptPO;
import com.dati.semantic.repository.po.ConceptRelationPO;
import com.dati.semantic.repository.po.MetricPO;
import com.dati.semantic.repository.po.SubjectPO;
import com.dati.semantic.repository.po.TableRelationPO;
import com.dati.semantic.repository.po.TermPO;
import com.dati.semantic.repository.po.TermRelationPO;
import com.dati.semantic.repository.po.ValidationCasePO;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Projects stored assets onto {@link com.dati.semantic.domain.model.SemanticPackage} entries. Export builds the
 * package with these projections and import compares target objects through them, so "unchanged" means the
 * target would export exactly what the package holds.
 */
final class SemanticPackageProjection {

    private SemanticPackageProjection() {
    }

    static TableEntry table(TableInfoPO po, List<ColumnEntry> columns) {
        return new TableEntry(po.getSchema(), po.getName(), po.getDescription(), copy(po.getAliases()),
            po.getTimeColumn(), po.isTimeWindowRequired(), po.getMaxRangeDays(), po.isSqlBlocked(), columns);
    }

    static ColumnEntry column(ColumnInfoPO po, List<ValueEntry> values) {
        return new ColumnEntry(po.getName(), po.getDescription(), copy(po.getAliases()), po.isExtractValueEnabled(),
            values);
    }

    static ValueEntry value(ColumnValuePO po) {
        return new ValueEntry(po.getValue(), copy(po.getSynonyms()));
    }

    static SubjectEntry subject(SubjectPO po) {
        return new SubjectEntry(po.getName(), po.getDescription(), copy(po.getAliases()), List.of(), List.of(),
            List.of(), List.of(), List.of(), List.of(), List.of());
    }

    static TableRef tableRef(TableInfoPO table) {
        return new TableRef(table.getSchema(), table.getName());
    }

    static ColumnRef columnRef(TableInfoPO table, String column) {
        return new ColumnRef(table.getSchema(), table.getName(), column);
    }

    static TermEntry term(TermPO po, List<TermLink> links) {
        return new TermEntry(po.getName(), po.getDescription(), copy(po.getAliases()), links);
    }

    static TermLink link(TermRelationPO po, TableInfoPO table) {
        return new TermLink(table.getSchema(), table.getName(), po.getEntityType(), po.getFieldName());
    }

    static RelationEntry relation(TableRelationPO po, TableInfoPO fact, TableInfoPO dimension) {
        return new RelationEntry(columnRef(fact, po.getFactColumn()), columnRef(dimension, po.getDimensionColumn()),
            po.getCardinality(), po.getOwner(), po.getDescription());
    }

    static ConceptEntry concept(ConceptPO po, TableInfoPO table) {
        return new ConceptEntry(po.getCode(), po.getName(), po.getDescription(), copy(po.getSynonyms()),
            tableRef(table), po.getPrimaryKeyColumn(), po.getDisplayColumn());
    }

    static ConceptRelationEntry conceptRelation(ConceptRelationPO po, String from, String to, JoinRef relation) {
        return new ConceptRelationEntry(from, to, po.getName(), po.getDescription(), po.getCardinality(), relation);
    }

    static MetricEntry metric(MetricPO po, String concept) {
        return new MetricEntry(po.getCode(), po.getName(), po.getDescription(), copy(po.getAliases()), po.getOwner(),
            po.getGrain(), po.getTimeField(), po.getTimeZone(), copy(po.getAllowedDimensions()),
            copy(po.getDimensionMappings()), po.getMeasureExpression(), po.getNumeratorExpression(),
            po.getDenominatorExpression(), po.getFirstPassDedup(), concept, po.getPermissionDimension(),
            po.getFactSchema(), po.getFactTableName(), po.getSqlTemplate(), copy(po.getParameters()),
            po.getTimeout(), po.getMaxRows());
    }

    static ValidationCaseEntry validationCase(ValidationCasePO po, String metric, String baselineMetric) {
        return new ValidationCaseEntry(po.getName(), po.getDescription(), metric, baselineMetric, po.getQuestion(),
            po.getArguments(), copy(po.getDimensions()), po.getAssertionType(), po.getExpectedValue(),
            po.getAbsoluteTolerance(), po.getRelativeTolerance(), po.getOwner(), Boolean.TRUE.equals(po.getEnabled()));
    }

    /** Scope of a service; {@code subjectName} is null for a whole-data-source scope. */
    static ScopeEntry scope(McpServiceDataScopePO po, String subjectName) {
        return new ScopeEntry(po.getScopeType(), subjectName, po.getAccessMode(), copy(po.getAllowedSchemas()));
    }

    /** Effective prebuilt tool of a service: its stored row, or the tool type defaults when none is stored. */
    static PrebuiltToolEntry prebuiltTool(McpToolType type, McpPrebuiltToolConfigPO po) {
        if (po == null) {
            return prebuiltTool(type, type.isDefaultEnabled(), type.getDefaultConfig());
        }
        return prebuiltTool(type, Boolean.TRUE.equals(po.getEnabled()),
            McpPrebuiltToolConfigMapper.parseConfig(po.getConfig(), type));
    }

    static PrebuiltToolEntry prebuiltTool(McpToolType type, boolean enabled, ToolConfig config) {
        return new PrebuiltToolEntry(type, enabled, JsonUtils.parseJson(JsonUtils.toJson(config)));
    }

    /** Reads an imported prebuilt config as the config class of its tool type. */
    static ToolConfig prebuiltConfig(McpToolType type, JsonNode config) {
        return McpPrebuiltToolConfigMapper.parseConfig(config == null || config.isNull() ? null
            : JsonUtils.toJson(config), type);
    }

    static CustomToolEntry customTool(McpCustomToolPO po) {
        var model = McpCustomToolMapper.toModel(po);
        return new CustomToolEntry(model.getName(), model.getTitle(), model.getDescription(), model.getToolType(),
            model.isEnabled(), customToolConfig((ToolConfig.ParamSqlConfig) model.getConfig()));
    }

    static CustomToolConfig customToolConfig(ToolConfig.ParamSqlConfig config) {
        return new CustomToolConfig(config.getSqlTemplate(), copy(config.getParameters()), config.getTimeout(),
            config.getMaxRows(), config.getReadOnly(), config.getIdempotent(), config.getDestructive());
    }

    /** The custom tool config bound to {@code dataSourceId}. */
    static ToolConfig.ParamSqlConfig paramSqlConfig(CustomToolConfig config, String dataSourceId) {
        var result = new ToolConfig.ParamSqlConfig();
        result.setDataSourceId(dataSourceId);
        result.setSqlTemplate(config.sqlTemplate());
        result.setParameters(new ArrayList<>(config.parameters()));
        result.setTimeout(config.timeout());
        result.setMaxRows(config.maxRows());
        result.setReadOnly(config.readOnly());
        result.setIdempotent(config.idempotent());
        result.setDestructive(config.destructive());
        return result;
    }

    static PromptEntry prompt(McpPromptPO po) {
        var model = McpPromptMapper.toModel(po);
        return new PromptEntry(model.getName(), model.getDescription(), model.isEnabled(), model.getContent(),
            copy(model.getParameters()));
    }

    // ── a target object after the import updates it ──
    // The writer passes null for a field the package leaves empty wherever the service keeps the stored value for
    // null, so these keep the stored value too. Import compares a stored object with its updated form: equal means
    // the import leaves it unchanged.

    static boolean unchanged(TableEntry stored, TableEntry entry) {
        return stored.equals(updated(stored, entry));
    }

    static boolean unchanged(ColumnEntry stored, ColumnEntry entry) {
        return stored.equals(updated(stored, entry));
    }

    static boolean unchanged(MetricEntry stored, MetricEntry entry) {
        return stored.equals(updated(stored, entry));
    }

    static boolean unchanged(ValidationCaseEntry stored, ValidationCaseEntry entry) {
        return stored.equals(updated(stored, entry));
    }

    static boolean unchanged(CustomToolEntry stored, CustomToolEntry entry) {
        return stored.equals(updated(stored, entry));
    }

    static boolean unchanged(PromptEntry stored, PromptEntry entry) {
        return stored.equals(updated(stored, entry));
    }

    /** A table keeps its registered schema and name, and its max range days when the entry has none. */
    static TableEntry updated(TableEntry stored, TableEntry entry) {
        return new TableEntry(stored.schema(), stored.name(), entry.description(), entry.aliases(), entry.timeColumn(),
            entry.timeWindowRequired(), entry.maxRangeDays() != null ? entry.maxRangeDays() : stored.maxRangeDays(),
            entry.sqlBlocked(), List.of());
    }

    /** Value extraction is only ever turned on: turning it off deletes the column's values. */
    static ColumnEntry updated(ColumnEntry stored, ColumnEntry entry) {
        return new ColumnEntry(stored.name(), entry.description(), entry.aliases(),
            stored.extractValueEnabled() || entry.extractValueEnabled(), List.of());
    }

    /** A metric keeps its timeout and row limit when the entry has none. */
    static MetricEntry updated(MetricEntry stored, MetricEntry entry) {
        return new MetricEntry(stored.code(), entry.name(), entry.description(), entry.aliases(), entry.owner(),
            entry.grain(), entry.timeField(), entry.timeZone(), entry.allowedDimensions(), entry.dimensionMappings(),
            entry.measureExpression(), entry.numeratorExpression(), entry.denominatorExpression(),
            entry.firstPassDedup(), entry.concept(), entry.permissionDimension(), entry.factSchema(),
            entry.factTableName(), entry.sqlTemplate(), entry.parameters(),
            entry.timeout() != null ? entry.timeout() : stored.timeout(),
            entry.maxRows() != null ? entry.maxRows() : stored.maxRows());
    }

    /**
     * A validation case as {@link ValidationCaseService#updateCase} leaves it: the metric never changes; the question,
     * assertion and baseline keep their stored value when the entry has none; the expected value and tolerances are
     * kept only where the resulting assertion uses them.
     */
    static ValidationCaseEntry updated(ValidationCaseEntry stored, ValidationCaseEntry entry) {
        String before = stored.assertionType() == null ? "EXECUTION_SUCCESS" : stored.assertionType();
        String after = entry.assertionType() != null ? entry.assertionType() : before;
        String baseline = ValidationCaseService.METRIC_RECONCILIATION.equals(after)
            ? (entry.baselineMetric() != null ? entry.baselineMetric() : stored.baselineMetric()) : null;
        boolean expectsValue = ValidationCaseService.usesExpectedValue(after);
        String expected = expectsValue && entry.expectedValue() != null ? entry.expectedValue()
            : expectsValue && before.equals(after) ? stored.expectedValue() : null;
        boolean tolerates = ValidationCaseService.usesTolerance(after);
        return new ValidationCaseEntry(entry.name(), entry.description(), stored.metric(), baseline,
            entry.question() != null ? entry.question() : stored.question(), entry.arguments(), entry.dimensions(),
            entry.assertionType() != null ? entry.assertionType() : stored.assertionType(), expected,
            tolerates ? entry.absoluteTolerance() : null, tolerates ? entry.relativeTolerance() : null, entry.owner(),
            entry.enabled());
    }

    /** A custom tool keeps its description and tool type when the entry has none. */
    static CustomToolEntry updated(CustomToolEntry stored, CustomToolEntry entry) {
        return new CustomToolEntry(stored.name(), entry.title(),
            entry.description() != null ? entry.description() : stored.description(),
            entry.toolType() != null ? entry.toolType() : stored.toolType(), entry.enabled(), entry.config());
    }

    /** A prompt keeps its content when the entry has none. */
    static PromptEntry updated(PromptEntry stored, PromptEntry entry) {
        return new PromptEntry(stored.name(), entry.description(), entry.enabled(),
            entry.content() != null ? entry.content() : stored.content(), entry.parameters());
    }

    /** Display key of a table: {@code schema.name}. */
    static String tableKey(String schema, String name) {
        return schema == null || schema.isBlank() ? name : schema + "." + name;
    }

    static String tableKey(TableRef ref) {
        return tableKey(ref.schema(), ref.name());
    }

    static String columnKey(ColumnRef ref) {
        return tableKey(ref.schema(), ref.table()) + "." + ref.column();
    }

    /** Matching key of a table: schema exact, name case-insensitive, as tables are registered. */
    static String tableMatchKey(String schema, String name) {
        return Objects.toString(schema, "") + '\u0000' + name.toLowerCase(Locale.ROOT);
    }

    static String tableMatchKey(TableRef ref) {
        return tableMatchKey(ref.schema(), ref.name());
    }

    private static <T> List<T> copy(List<T> values) {
        return values == null ? List.of() : new ArrayList<>(values);
    }

    static <K, V> V single(Map<K, List<V>> groups, K key) {
        List<V> matches = groups.get(key);
        return matches == null || matches.size() != 1 ? null : matches.getFirst();
    }
}
