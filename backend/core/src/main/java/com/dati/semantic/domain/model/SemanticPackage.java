package com.dati.semantic.domain.model;

import com.dati.db.DbType;
import com.dati.mcp.domain.model.McpDataScopeAccessMode;
import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.model.PromptParameter;
import com.dati.mcp.domain.model.ToolParameter;
import com.dati.semantic.domain.TermRelationType;
import io.swagger.v3.oas.annotations.media.Schema;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Portable copy of the semantic assets of one data source. Objects reference each other by natural keys
 * (schema and table name, subject name, concept or metric code) instead of ids, so a package can be imported
 * into another environment. Lists are never null and blank strings read as null, so two packages describing
 * the same assets are equal.
 */
public record SemanticPackage(String format, Integer version, Instant exportedAt, String platformVersion,
                              DataSourceEntry dataSource, List<TableEntry> tables, List<SubjectEntry> subjects,
                              List<McpServiceEntry> mcpServices) {

    public static final String FORMAT = "xiaoai.semantic-package";
    public static final int VERSION = 1;

    public SemanticPackage {
        tables = list(tables);
        subjects = list(subjects);
        mcpServices = list(mcpServices);
    }

    @Schema(name = "SemanticPackageDataSource")
    public record DataSourceEntry(String name, String description, DbType type, String jdbcUrl, String username) {
        public DataSourceEntry {
            description = text(description);
        }
    }

    @Schema(name = "SemanticPackageTable")
    public record TableEntry(String schema, String name, String description, List<String> aliases,
                             String timeColumn, boolean timeWindowRequired, Integer maxRangeDays, boolean sqlBlocked,
                             List<ColumnEntry> columns) {
        public TableEntry {
            description = text(description);
            aliases = list(aliases);
            timeColumn = text(timeColumn);
            columns = list(columns);
        }

        /** The table's own fields, without its columns. */
        public TableEntry ownFields() {
            return new TableEntry(schema, name, description, aliases, timeColumn, timeWindowRequired, maxRangeDays,
                sqlBlocked, List.of());
        }

        public TableRef ref() {
            return new TableRef(schema, name);
        }
    }

    @Schema(name = "SemanticPackageColumn")
    public record ColumnEntry(String name, String description, List<String> aliases, boolean extractValueEnabled,
                              List<ValueEntry> values) {
        public ColumnEntry {
            description = text(description);
            aliases = list(aliases);
            values = list(values);
        }

        /** The column's own fields, without its curated values. */
        public ColumnEntry ownFields() {
            return new ColumnEntry(name, description, aliases, extractValueEnabled, List.of());
        }
    }

    @Schema(name = "SemanticPackageColumnValue")
    public record ValueEntry(String value, List<String> synonyms) {
        public ValueEntry {
            synonyms = list(synonyms);
        }
    }

    @Schema(name = "SemanticPackageTableRef")
    public record TableRef(String schema, String name) {
    }

    @Schema(name = "SemanticPackageColumnRef")
    public record ColumnRef(String schema, String table, String column) {
        public TableRef tableRef() {
            return new TableRef(schema, table);
        }
    }

    @Schema(name = "SemanticPackageJoin")
    public record JoinRef(ColumnRef fact, ColumnRef dimension) {
    }

    @Schema(name = "SemanticPackageSubject")
    public record SubjectEntry(String name, String description, List<String> aliases, List<TableRef> tables,
                               List<TermEntry> terms, List<RelationEntry> relations, List<ConceptEntry> concepts,
                               List<ConceptRelationEntry> conceptRelations, List<MetricEntry> metrics,
                               List<ValidationCaseEntry> validationCases) {
        public SubjectEntry {
            description = text(description);
            aliases = list(aliases);
            tables = list(tables);
            terms = list(terms);
            relations = list(relations);
            concepts = list(concepts);
            conceptRelations = list(conceptRelations);
            metrics = list(metrics);
            validationCases = list(validationCases);
        }

        /** The subject's own fields, without its tables and child objects. */
        public SubjectEntry ownFields() {
            return new SubjectEntry(name, description, aliases, List.of(), List.of(), List.of(), List.of(), List.of(),
                List.of(), List.of());
        }
    }

    @Schema(name = "SemanticPackageTerm")
    public record TermEntry(String name, String description, List<String> aliases, List<TermLink> links) {
        public TermEntry {
            description = text(description);
            aliases = list(aliases);
            links = list(links);
        }

        /** The term's own fields, without its links. */
        public TermEntry ownFields() {
            return new TermEntry(name, description, aliases, List.of());
        }
    }

    /** A table or field a term is linked to; {@code fieldName} is null for a table link. */
    @Schema(name = "SemanticPackageTermLink")
    public record TermLink(String schema, String table, TermRelationType entityType,
                           @Schema(nullable = true) String fieldName) {
        public TermLink {
            fieldName = text(fieldName);
        }

        public TableRef tableRef() {
            return new TableRef(schema, table);
        }
    }

    @Schema(name = "SemanticPackageTableRelation")
    public record RelationEntry(ColumnRef fact, ColumnRef dimension, String cardinality, String owner,
                                String description) {
        public RelationEntry {
            owner = text(owner);
            description = text(description);
        }

        public JoinRef join() {
            return new JoinRef(fact, dimension);
        }
    }

    @Schema(name = "SemanticPackageConcept")
    public record ConceptEntry(String code, String name, String definition, List<String> synonyms, TableRef table,
                               String primaryKeyColumn, @Schema(nullable = true) String displayColumn) {
        public ConceptEntry {
            synonyms = list(synonyms);
            displayColumn = text(displayColumn);
        }
    }

    /** Relation between two concepts of the subject, carried by the table relation {@code relation}. */
    @Schema(name = "SemanticPackageConceptRelation")
    public record ConceptRelationEntry(String from, String to, String name, String definition,
                                       ConceptRelation.Cardinality cardinality, JoinRef relation) {
    }

    /** Semantic definition of a metric; tables are referenced by schema and name, the owning concept by code. */
    @Schema(name = "SemanticPackageMetric")
    public record MetricEntry(String code, String name, String description, List<String> aliases, String owner,
                              String grain, String timeField, String timeZone, List<String> allowedDimensions,
                              List<MetricDimension> dimensionMappings, String measureExpression,
                              String numeratorExpression, String denominatorExpression, FirstPassDedup firstPassDedup,
                              @Schema(nullable = true) String concept, String permissionDimension, String factSchema,
                              String factTableName, String sqlTemplate, List<MetricParameter> parameters,
                              Integer timeout, Integer maxRows) {
        public MetricEntry {
            name = text(name);
            description = text(description);
            aliases = list(aliases);
            owner = text(owner);
            grain = text(grain);
            timeField = text(timeField);
            timeZone = text(timeZone);
            allowedDimensions = list(allowedDimensions);
            dimensionMappings = list(dimensionMappings);
            measureExpression = text(measureExpression);
            numeratorExpression = text(numeratorExpression);
            denominatorExpression = text(denominatorExpression);
            if (firstPassDedup != null && firstPassDedup.isEmpty()) {
                firstPassDedup = null;
            }
            concept = text(concept);
            permissionDimension = text(permissionDimension);
            factSchema = text(factSchema);
            factTableName = text(factTableName);
            sqlTemplate = text(sqlTemplate);
            parameters = list(parameters);
        }
    }

    /** Validation case of a metric; metrics are referenced by code. Last-run results are not part of a package. */
    @Schema(name = "SemanticPackageValidationCase")
    public record ValidationCaseEntry(String name, String description, String metric,
                                      @Schema(nullable = true) String baselineMetric, String question,
                                      Map<String, Object> arguments, List<String> dimensions, String assertionType,
                                      String expectedValue, String absoluteTolerance, String relativeTolerance,
                                      String owner, boolean enabled) {
        public ValidationCaseEntry {
            description = text(description);
            baselineMetric = text(baselineMetric);
            arguments = arguments == null ? Map.of() : arguments;
            dimensions = list(dimensions);
            expectedValue = text(expectedValue);
            absoluteTolerance = text(absoluteTolerance);
            relativeTolerance = text(relativeTolerance);
            owner = text(owner);
        }
    }

    /** Draft configuration of an MCP service whose every scope lies inside the exported data source. */
    @Schema(name = "SemanticPackageMcpService")
    public record McpServiceEntry(String code, String name, String description, Integer callTimeoutSeconds,
                                  List<ScopeEntry> scopes, List<PrebuiltToolEntry> prebuiltTools,
                                  List<CustomToolEntry> customTools, List<PromptEntry> prompts) {
        public McpServiceEntry {
            description = text(description);
            scopes = list(scopes);
            prebuiltTools = list(prebuiltTools);
            customTools = list(customTools);
            prompts = list(prompts);
        }
    }

    /** A service scope: the whole data source, or one subject referenced by name. */
    @Schema(name = "SemanticPackageMcpScope")
    public record ScopeEntry(McpDataScopeType type, @Schema(nullable = true) String subject,
                             McpDataScopeAccessMode accessMode, List<String> allowedSchemas) {
        public ScopeEntry {
            subject = text(subject);
            allowedSchemas = list(allowedSchemas);
        }
    }

    @Schema(name = "SemanticPackagePrebuiltTool")
    public record PrebuiltToolEntry(McpToolType toolType, boolean enabled, JsonNode config) {
    }

    /** Custom SQL tool; its data source is the import target, so the package does not name one. */
    @Schema(name = "SemanticPackageCustomTool")
    public record CustomToolEntry(String name, @Schema(nullable = true) String title, String description,
                                  McpToolType toolType, boolean enabled, CustomToolConfig config) {
        public CustomToolEntry {
            title = text(title);
        }
    }

    @Schema(name = "SemanticPackageCustomToolConfig")
    public record CustomToolConfig(String sqlTemplate, List<ToolParameter> parameters, int timeout, int maxRows,
                                   Boolean readOnly, Boolean idempotent, Boolean destructive) {
        public CustomToolConfig {
            parameters = list(parameters);
        }
    }

    @Schema(name = "SemanticPackagePrompt")
    public record PromptEntry(String name, String description, boolean enabled, String content,
                              List<PromptParameter> parameters) {
        public PromptEntry {
            description = text(description);
            parameters = list(parameters);
        }
    }

    private static <T> List<T> list(List<T> values) {
        return values == null ? List.of() : values;
    }

    private static String text(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
