package com.dati.mcp.domain.service;

import com.dati.datasource.domain.model.DataSourceDef;
import com.dati.datasource.domain.model.TableDef;
import com.dati.datasource.domain.service.DataSourceService;
import com.dati.datasource.domain.service.JdbcMetaService;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.db.Table;
import com.dati.db.analysis.TableRef;
import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.domain.model.McpServiceDataScope;
import com.dati.mcp.domain.model.McpServiceSnapshot;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.model.param.ListTablesArgs;
import com.dati.mcp.server.pojo.TableListData;
import com.dati.mcp.server.pojo.ToolTestData;
import com.dati.semantic.domain.model.TermDef;
import com.dati.semantic.domain.service.TermService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * LIST_TABLES executor: lists the full table inventory (schema/name/description/aliases)
 * of all data sources in the service's data scope, plus all business terms under subjects
 * in the data scope. Table-level only — the LLM is expected to follow up with
 * GET_TABLE_INFO (get_table_schema) for column details.
 */
@Slf4j
@Component
public class ListTablesExecutor implements ToolExecutor {

    private final TableInfoDAO tableInfoDAO;
    private final DataSourceService dataSourceService;
    private final TermService termService;
    private final JdbcMetaService jdbcMetaService;
    private final int maxPhysicalTablesPerDataSource;

    public ListTablesExecutor(TableInfoDAO tableInfoDAO,
                              DataSourceService dataSourceService,
                              TermService termService,
                              JdbcMetaService jdbcMetaService,
                              @Value("${dati.mcp.list-tables.max-physical-tables-per-datasource:1000}")
                              int maxPhysicalTablesPerDataSource) {
        this.tableInfoDAO = tableInfoDAO;
        this.dataSourceService = dataSourceService;
        this.termService = termService;
        this.jdbcMetaService = jdbcMetaService;
        this.maxPhysicalTablesPerDataSource = Math.max(0, maxPhysicalTablesPerDataSource);
    }

    @Override
    public McpToolType getToolType() {
        return McpToolType.LIST_TABLES;
    }

    @Override
    public ToolTestData execute(ToolExecutionContext ctx) {
        if (ctx.scopeItems().isEmpty()) {
            return new TableListData(List.of(), List.of());
        }

        ListTablesArgs args = ctx.args(ListTablesArgs.class);
        String filter = normalizeFilter(args.keyword());
        Integer limit = args.limit();

        List<String> subjectIds = ctx.scopeItems().stream()
                .filter(s -> s.getScopeType() == McpDataScopeType.SUBJECT)
                .map(McpServiceDataScope::getReferenceId)
                .distinct()
                .toList();

        List<TermDef> termDefs = List.of();
        if (!subjectIds.isEmpty()) {
            termDefs = termService.getTermsBySubjectIds(subjectIds).stream()
                    .map(t -> new TermDef(t.name(), t.description(), t.subjectName()))
                    .filter(t -> filter == null || matchesTerm(t, filter))
                    .toList();
        }

        Set<String> dsIds = McpScopeResolution.resolvedDataSourceIds(ctx.scopeItems());
        if (dsIds.isEmpty()) {
            return new TableListData(List.of(), termDefs);
        }

        Map<String, DataSourceService.DsBrief> briefs = dataSourceService.getDataSourceBriefs(dsIds);
        List<DataSourceDef> groups = new ArrayList<>();
        Set<ScopedTableKey> retainedTables = new LinkedHashSet<>();
        for (String dsId : dsIds) {
            DataSourceService.DsBrief brief = briefs.get(dsId);
            if (brief == null) {
                continue;
            }
            List<TableInfoPO> importedTables = tableInfoDAO.findByDataSourceId(dsId);
            Set<String> allowedSchemas = McpDataScopeSchemas.allowedSchemas(ctx.scopeItems(), dsId);
            List<TableDef> tableDefs = buildTableDefs(dsId, importedTables, allowedSchemas,
                McpScopeResolution.frozenTableRefs(ctx.scopeItems(), dsId));
            if (filter != null) {
                tableDefs = tableDefs.stream().filter(t -> matchesTable(t, filter)).toList();
            }
            if (limit != null && tableDefs.size() > limit) {
                tableDefs = List.copyOf(tableDefs.subList(0, limit));
            }
            if (tableDefs.isEmpty()) {
                continue;
            }
            for (TableDef table : tableDefs) {
                retainedTables.add(new ScopedTableKey(dsId, table.schema(), table.table()));
            }
            groups.add(new DataSourceDef(dsId,
                brief.name(),
                brief.dbType() != null ? brief.dbType().name() : null,
                brief.defaultSchema(),
                brief.description(),
                tableDefs));
        }
        List<McpServiceSnapshot.TableRelationDraft> relations = ctx.relations().stream()
            .filter(relation -> McpScopeResolution.relationAllowed(ctx.scopeItems(), relation))
            .filter(relation -> filter == null || touchesAny(relation, retainedTables) || matchesRelation(relation, filter))
            .toList();
        return new TableListData(groups, termDefs, relations);
    }

    private List<TableDef> buildTableDefs(String dsId, List<TableInfoPO> importedTables,
                                          Set<String> allowedSchemas, Set<TableRef> frozenTables) {
        List<TableDef> tableDefs = new ArrayList<>();
        Set<TableKey> seen = new LinkedHashSet<>();

        for (TableInfoPO table : importedTables) {
            boolean includedBySchema = allowedSchemas.contains(table.getSchema());
            boolean includedByFrozenScope = frozenTables.contains(new TableRef(table.getSchema(), table.getName()));
            if (!includedBySchema && !includedByFrozenScope) {
                continue;
            }
            TableKey key = new TableKey(table.getSchema(), table.getName());
            if (seen.add(key)) {
                tableDefs.add(new TableDef(table.getName(), table.getSchema(),
                    table.getDescription(), table.getAliases(), null));
            }
        }

        for (TableRef frozen : frozenTables) {
            TableKey key = new TableKey(frozen.schema(), frozen.name());
            if (seen.add(key)) {
                tableDefs.add(new TableDef(frozen.name(), frozen.schema(), null, List.of(), null));
            }
        }

        int physicalCount = 0;
        boolean truncated = false;
        for (String schema : allowedSchemas) {
            try {
                for (Table table : jdbcMetaService.getTables(dsId, schema)) {
                    TableKey key = new TableKey(schema, table.name());
                    if (!seen.add(key)) {
                        continue;
                    }
                    if (physicalCount >= maxPhysicalTablesPerDataSource) {
                        truncated = true;
                        break;
                    }
                    tableDefs.add(new TableDef(table.name(), schema, table.comment(),
                        List.of(), null));
                    physicalCount++;
                }
            } catch (Exception e) {
                log.warn("Failed to read physical tables for data source {} schema {}: {}",
                    dsId, schema, e.getMessage());
            }
            if (truncated) {
                break;
            }
        }
        if (truncated) {
            log.warn("Physical table listing truncated for data source {} at {} tables (limit {})",
                dsId, physicalCount, maxPhysicalTablesPerDataSource);
        }

        return tableDefs;
    }

    private static String normalizeFilter(String keyword) {
        if (keyword == null) {
            return null;
        }
        String trimmed = keyword.trim();
        return trimmed.isEmpty() ? null : trimmed.toLowerCase(Locale.ROOT);
    }

    private static boolean matchesTable(TableDef table, String filter) {
        if (contains(table.table(), filter) || contains(table.schema(), filter) || contains(table.description(), filter)) {
            return true;
        }
        return table.aliases() != null && table.aliases().stream().anyMatch(alias -> contains(alias, filter));
    }

    private static boolean matchesTerm(TermDef term, String filter) {
        return contains(term.name(), filter) || contains(term.description(), filter)
            || contains(term.subjectName(), filter);
    }

    private static boolean touchesAny(McpServiceSnapshot.TableRelationDraft relation, Set<ScopedTableKey> tables) {
        return tables.stream().anyMatch(table ->
            endpointMatches(table, relation.factDataSourceId(), relation.factSchema(), relation.factTableName())
                || endpointMatches(table, relation.dimensionDataSourceId(), relation.dimensionSchema(),
                    relation.dimensionTableName()));
    }

    private static boolean endpointMatches(ScopedTableKey table, String dsId, String schema, String tableName) {
        return Objects.equals(table.dsId(), dsId)
            && Objects.equals(table.schema(), schema)
            && Objects.equals(table.name(), tableName);
    }

    private static boolean matchesRelation(McpServiceSnapshot.TableRelationDraft relation, String filter) {
        return contains(relation.factTableName(), filter) || contains(relation.dimensionTableName(), filter)
            || contains(relation.factColumn(), filter) || contains(relation.dimensionColumn(), filter);
    }

    private static boolean contains(String value, String filter) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(filter);
    }

    private record TableKey(String schema, String name) {
    }

    private record ScopedTableKey(String dsId, String schema, String name) {
    }
}
