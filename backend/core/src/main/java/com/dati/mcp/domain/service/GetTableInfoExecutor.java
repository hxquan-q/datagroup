package com.dati.mcp.domain.service;

import com.dati.datasource.domain.model.ColumnDef;
import com.dati.datasource.domain.model.DataSource;
import com.dati.datasource.domain.model.TableDef;
import com.dati.datasource.domain.service.DataSourceService;
import com.dati.datasource.domain.service.TableMetadataService;
import com.dati.datasource.domain.service.TableMetadataService.TableMeta;
import com.dati.mcp.domain.model.McpServiceSnapshot;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.model.param.GetTableInfoArgs;
import com.dati.mcp.server.pojo.TableMetadata;
import com.dati.mcp.server.pojo.ToolTestData;
import com.dati.permission.domain.service.RowPolicyService;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

@Component
public class GetTableInfoExecutor implements ToolExecutor {

    private final ScopeValidator scopeValidator;
    private final TableMetadataService tableMetadataService;
    private final DataSourceService dataSourceService;
    private final RowPolicyService rowPolicyService;

    public GetTableInfoExecutor(ScopeValidator scopeValidator,
                                 TableMetadataService tableMetadataService,
                                 DataSourceService dataSourceService,
                                 RowPolicyService rowPolicyService) {
        this.scopeValidator = scopeValidator;
        this.tableMetadataService = tableMetadataService;
        this.dataSourceService = dataSourceService;
        this.rowPolicyService = rowPolicyService;
    }

    @Override
    public McpToolType getToolType() {
        return McpToolType.GET_TABLE_INFO;
    }

    @Override
    public ToolTestData execute(ToolExecutionContext ctx) {
        GetTableInfoArgs args = ctx.args(GetTableInfoArgs.class);
        List<TableDef> entries = new ArrayList<>();
        List<TableKey> requestedTables = new ArrayList<>();
        for (GetTableInfoArgs.TableRef ref : args.tables()) {
            scopeValidator.validateDataSource(ctx.scopeItems(), ref.dataSourceId());

            String effectiveSchema = effectiveSchema(ref);
            if (effectiveSchema == null
                    || !McpScopeResolution.tableAllowed(ctx.scopeItems(), ref.dataSourceId(),
                            effectiveSchema, ref.table(), null)) {
                continue;
            }

            TableMeta meta = tableMetadataService
                    .getTableMeta(ref.dataSourceId(), effectiveSchema, ref.table())
                    .orElse(null);
            boolean physical = false;

            if (meta == null && McpDataScopeSchemas.allowedSchemas(ctx.scopeItems(), ref.dataSourceId())
                    .contains(effectiveSchema)) {
                meta = tableMetadataService
                        .getPhysicalTableMeta(ref.dataSourceId(), effectiveSchema, ref.table())
                        .orElse(null);
                physical = meta != null;
            }

            if (meta != null) {
                entries.add(toTableDef(ref, meta, physical));
                requestedTables.add(new TableKey(ref.dataSourceId(),
                    meta.schema() != null ? meta.schema() : ref.schema(), meta.tableName() != null ? meta.tableName() : ref.table()));
            }
        }
        List<McpServiceSnapshot.TableRelationDraft> relations = ctx.relations().stream()
            .filter(relation -> McpScopeResolution.relationAllowed(ctx.scopeItems(), relation))
            .filter(relation -> requestedTables.stream().anyMatch(table -> touches(relation, table)))
            .toList();
        return new TableMetadata(entries, relations);
    }

    private boolean touches(McpServiceSnapshot.TableRelationDraft relation, TableKey table) {
        return endpointMatches(table, relation.factDataSourceId(), relation.factSchema(), relation.factTableName())
            || endpointMatches(table, relation.dimensionDataSourceId(), relation.dimensionSchema(), relation.dimensionTableName());
    }

    private boolean endpointMatches(TableKey table, String dataSourceId, String schema, String tableName) {
        return Objects.equals(table.dataSourceId(), dataSourceId)
            && Objects.equals(table.schema(), schema)
            && Objects.equals(table.tableName(), tableName);
    }

    private record TableKey(String dataSourceId, String schema, String tableName) {
    }

    private TableDef toTableDef(GetTableInfoArgs.TableRef ref, TableMeta meta, boolean physical) {
        String table = physical ? meta.tableName() : ref.table();
        String schema = physical ? meta.schema() : ref.schema();
        String policySchema = schema != null ? schema : meta.schema();
        TableDef definition = new TableDef(table, schema, meta.description(),
                meta.aliases(), meta.columns());
        return hideSamples(ref.dataSourceId(), policySchema, definition);
    }

    private TableDef hideSamples(String dataSourceId, String schema, TableDef definition) {
        if (!rowPolicyService.hasEnabledPolicy(dataSourceId, schema, definition.table())) {
            return definition;
        }
        List<ColumnDef> columns = definition.columns() == null ? null
                : definition.columns().stream()
                        .map(column -> new ColumnDef(column.name(), column.type(), column.comment(),
                                column.aliases(), List.of()))
                        .toList();
        return new TableDef(definition.table(), definition.schema(), definition.description(),
                definition.aliases(), columns);
    }

    private String effectiveSchema(GetTableInfoArgs.TableRef ref) {
        String schema = McpDataScopeSchemas.effectiveSchema(ref.schema(), null);
        return schema != null ? schema
                : McpDataScopeSchemas.effectiveSchema(ref.schema(), defaultSchema(ref.dataSourceId()));
    }

    private String defaultSchema(String dsId) {
        return dataSourceService.getDataSourceInternal(dsId)
                .map(DataSource::getDefaultSchema)
                .orElse(null);
    }
}
