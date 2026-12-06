package com.dati.mcp.server.pojo;

import com.dati.datasource.domain.model.DataSourceDef;
import com.dati.mcp.domain.model.McpServiceSnapshot;
import com.dati.semantic.domain.model.TermDef;
import java.util.List;

/**
 * Unified search result. Components serialize in declaration order, so callers read published metrics and
 * confirmed relations before raw tables.
 */
public record SearchHit(List<String> keywords,
                         List<SemanticCatalog.SemanticMetric> metrics,
                         List<McpServiceSnapshot.TableRelationDraft> relations,
                         List<TermDef> terms,
                         List<DataSourceDef> dataSources) implements ToolTestData {
    public SearchHit(List<String> keywords, List<DataSourceDef> dataSources, List<TermDef> terms) {
        this(keywords, List.of(), List.of(), terms, dataSources);
    }

    public SearchHit(List<String> keywords, List<DataSourceDef> dataSources, List<TermDef> terms,
                     List<McpServiceSnapshot.TableRelationDraft> relations) {
        this(keywords, List.of(), relations, terms, dataSources);
    }
}
