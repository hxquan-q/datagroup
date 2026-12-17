package com.dati.mcp.server.converter;

import com.dati.common.JsonUtils;
import com.dati.db.execution.QueryExecutionPipeline;
import com.dati.mcp.domain.model.McpServiceSnapshot;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.model.SqlPolicy;
import com.dati.mcp.domain.model.ToolConfig;
import com.dati.mcp.domain.model.ToolParameter;
import com.dati.mcp.domain.service.McpParameterSchemaGenerator;
import tools.jackson.core.type.TypeReference;
import io.modelcontextprotocol.spec.McpSchema;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Converts snapshot tool drafts into the MCP protocol {@link McpSchema.Tool} definitions that the published
 * endpoint and the playground expose. Deterministic order: prebuilt fixed order, then custom tools by name.
 * Governance-only metadata writes are never exposed. Custom tools whose name collides with an enabled prebuilt
 * tool, governance ones included (calls by that name resolve to the prebuilt tool), or with an earlier custom
 * tool are skipped.
 * Prebuilt schemas are generated from parameter records (single source of truth).
 */
@Component
public class ToolDefinitionConverter {

    private final McpParameterSchemaGenerator schemaGenerator;
    private final QueryExecutionPipeline pipeline;

    private static final List<McpToolType> PREBUILT_ORDER = List.of(
        McpToolType.SEARCH_METADATA, McpToolType.SEARCH_SEMANTICS, McpToolType.GET_TABLE_INFO,
        McpToolType.LIST_TABLES, McpToolType.QUERY_METRIC, McpToolType.INSPECT_METRIC, McpToolType.GET_SAMPLE_DATA,
        McpToolType.SEARCH_OBJECTS, McpToolType.EXECUTE_QUERY_BATCH,
        McpToolType.EXECUTE_SQL, McpToolType.REPORT_QUERY_SESSION, McpToolType.PARAMETERIZED_SQL);

    public ToolDefinitionConverter(McpParameterSchemaGenerator schemaGenerator, QueryExecutionPipeline pipeline) {
        this.schemaGenerator = schemaGenerator;
        this.pipeline = pipeline;
    }

    public List<McpSchema.Tool> convert(McpServiceSnapshot.SnapshotContent content) {
        List<McpSchema.Tool> tools = new ArrayList<>();
        Set<String> usedNames = new HashSet<>();
        if (content.getPrebuiltTools() != null) {
            content.getPrebuiltTools().stream()
                .filter(t -> t.enabled() && t.toolType() != null && t.toolType().isGovernanceOnly())
                .forEach(t -> usedNames.add(t.toolType().getToolName()));
            for (McpToolType type : PREBUILT_ORDER) {
                content.getPrebuiltTools().stream()
                    .filter(t -> t.toolType() == type && t.enabled())
                    .findFirst()
                    .ifPresent(t -> {
                        tools.add(buildPrebuilt(t));
                        usedNames.add(type.getToolName());
                    });
            }
        }
        if (content.getCustomTools() != null) {
            content.getCustomTools().stream()
                .filter(McpServiceSnapshot.CustomToolDraft::enabled)
                .sorted(Comparator.comparing(McpServiceSnapshot.CustomToolDraft::name))
                .filter(t -> usedNames.add(t.name()))
                .forEach(t -> tools.add(buildCustom(t)));
        }
        return tools;
    }

    private McpSchema.Tool buildPrebuilt(McpServiceSnapshot.PrebuiltToolDraft draft) {
        McpToolType type = draft.toolType();
        String description = type.getDescription();
        if (type == McpToolType.EXECUTE_SQL && draft.config() instanceof ToolConfig.ExecuteSqlConfig cfg) {
            description = formatExecuteSqlDescription(description, cfg.getSqlPolicy(), pipeline.rowLimit(cfg.getMaxRows()));
        }

        var builder = McpSchema.Tool.builder(type.getToolName(),
                schemaGenerator.generate(type.getParameterType()))
            .description(description);
        if (type.getTitle() != null) {
            builder.title(type.getTitle());
        }
        McpSchema.ToolAnnotations annotations = buildAnnotations(type.getAnnotationsJson());
        if (annotations != null) {
            builder.annotations(annotations);
        }
        return builder.build();
    }

    /**
     * Appends what the query pipeline enforces: it runs read-only SELECT statements only, whatever else the
     * policy enables, and returns at most maxRows rows.
     */
    private String formatExecuteSqlDescription(String baseDescription, SqlPolicy policy, int maxRows) {
        String base;
        if (baseDescription == null) {
            base = "";
        } else if (baseDescription.endsWith(".")) {
            base = baseDescription.substring(0, baseDescription.length() - 1);
        } else {
            base = baseDescription;
        }

        StringBuilder sb = new StringBuilder(base);

        if (policy != null) {
            String allowed = policy.isAllowSelect() ? "SELECT" : "NONE";
            if (policy.isAllowMulti()) {
                allowed += " (multi-statement supported)";
            }
            sb.append(". Allowed operations: ").append(allowed);
        }
        sb.append(". Max rows: ").append(maxRows);
        return sb.toString();
    }

    /** Parses the enum-declared annotations JSON; null/blank means no annotations. */
    private McpSchema.ToolAnnotations buildAnnotations(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        Map<String, Object> map = JsonUtils.fromJson(json, new TypeReference<>() {});
        return McpSchema.ToolAnnotations.builder()
            .readOnlyHint((Boolean) map.get("readOnlyHint"))
            .destructiveHint((Boolean) map.get("destructiveHint"))
            .idempotentHint((Boolean) map.get("idempotentHint"))
            .openWorldHint((Boolean) map.get("openWorldHint"))
            .build();
    }

    private McpSchema.Tool buildCustom(McpServiceSnapshot.CustomToolDraft t) {
        var builder = McpSchema.Tool.builder(t.name(), buildInputSchema(t))
            .description(t.description());
        if (t.title() != null && !t.title().isBlank()) {
            builder.title(t.title());
        }
        if (t.toolType() == McpToolType.PARAMETERIZED_SQL && t.config() instanceof ToolConfig.ParamSqlConfig cfg) {
            if (cfg.getReadOnly() != null || cfg.getDestructive() != null || cfg.getIdempotent() != null) {
                builder.annotations(McpSchema.ToolAnnotations.builder()
                    .readOnlyHint(cfg.getReadOnly())
                    .destructiveHint(cfg.getDestructive())
                    .idempotentHint(cfg.getIdempotent())
                    .build());
            }
        }
        return builder.build();
    }

    /** Prebuilt: schema generated from parameter record. PARAMETERIZED_SQL custom: generated from ToolParameter list. */
    private Map<String, Object> buildInputSchema(McpServiceSnapshot.CustomToolDraft t) {
        if (t.toolType() == McpToolType.PARAMETERIZED_SQL && t.config() instanceof ToolConfig.ParamSqlConfig cfg) {
            return buildParamSqlSchema(cfg.getParameters());
        }
        if (t.toolType() != null && t.toolType().isPrebuilt()) {
            return schemaGenerator.generate(t.toolType().getParameterType());
        }
        Map<String, Object> empty = new HashMap<>();
        empty.put("type", "object");
        empty.put("additionalProperties", false);
        return empty;
    }

    private Map<String, Object> buildParamSqlSchema(List<ToolParameter> parameters) {
        Map<String, Object> schema = new HashMap<>();
        schema.put("type", "object");
        Map<String, Object> properties = new HashMap<>();
        List<String> required = new ArrayList<>();
        if (parameters != null) {
            for (ToolParameter p : parameters) {
                Map<String, Object> prop = new HashMap<>();
                prop.put("type", jsonSchemaType(p.getType()));
                if (p.getDescription() != null) {
                    prop.put("description", p.getDescription());
                }
                if (p.getDefaultValue() != null) {
                    prop.put("default", p.getDefaultValue());
                }
                properties.put(p.getName(), prop);
                if (p.isRequired()) {
                    required.add(p.getName());
                }
            }
        }
        schema.put("properties", properties);
        if (!required.isEmpty()) {
            schema.put("required", required);
        }
        return schema;
    }

    private String jsonSchemaType(String toolParamType) {
        return switch (toolParamType == null ? "" : toolParamType) {
            case "Number" -> "number";
            case "Boolean" -> "boolean";
            case "Array" -> "array";
            default -> "string";   // String / DateTime / unknown
        };
    }
}
