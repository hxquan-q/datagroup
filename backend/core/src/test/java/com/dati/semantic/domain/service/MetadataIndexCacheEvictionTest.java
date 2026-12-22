package com.dati.semantic.domain.service;

import com.dati.TestFixtures;
import com.dati.datasource.domain.model.TableInfo;
import com.dati.datasource.repository.dao.ColumnInfoDAO;
import com.dati.datasource.repository.dao.TableForeignKeyDAO;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.datasource.domain.service.DatasourceRefreshedEvent;
import com.dati.datasource.domain.service.JdbcMetaService;
import com.dati.datasource.domain.service.TableService;
import com.dati.datasource.domain.service.TableStructureSyncService;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.model.McpServiceSnapshot;
import com.dati.mcp.domain.service.ToolResultCache;
import com.dati.mcp.server.pojo.SqlExecution;
import com.dati.mcp.server.pojo.StatementResult;
import com.dati.mcp.server.pojo.TableListData;
import com.dati.mcp.server.pojo.ToolTestData;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.model.ConceptRelation;
import com.dati.semantic.domain.model.MetadataIndexRefreshedEvent;
import com.dati.semantic.repository.dao.SubjectTableDAO;
import com.dati.semantic.repository.dao.TableRelationDAO;
import com.dati.semantic.repository.dao.TermRelationDAO;
import com.dati.semantic.domain.service.SemanticRevisionRegistry.IndexSyncStatus;
import com.dati.semantic.domain.service.SemanticRevisionRegistry.ObjectType;
import com.dati.semantic.repository.po.ConceptPO;
import com.dati.semantic.repository.po.ConceptRelationPO;
import com.dati.semantic.repository.po.SubjectTablePO;
import com.dati.semantic.repository.po.TableRelationPO;
import com.dati.semantic.search.SemanticSearchEngine;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("Live metadata index sync and L1 cache eviction ordering tests")
class MetadataIndexCacheEvictionTest {

    @Test
    @DisplayName("evicts L1 metadataTier only after index update succeeds, and never evicts on index failure")
    void evictsL1OnlyAfterSuccessfulIndexWrite() {
        ToolResultCache cache = new ToolResultCache();
        List<String> order = new ArrayList<>();
        ApplicationEventPublisher publisher = event -> {
            if (event instanceof MetadataIndexRefreshedEvent refreshed) {
                order.add("evict:" + refreshed.datasourceId() + ":" + refreshed.subjectId());
                cache.onMetadataIndexRefreshed(refreshed);
            }
        };
        SemanticRevisionRegistry registry = new SemanticRevisionRegistry(publisher);

        var scopeDs1 = new ToolResultCache.Scope("svc1", 1, "u1", "p1", Set.of("sub1"), Set.of("ds1"));
        var scopeDs2 = new ToolResultCache.Scope("svc2", 1, "u1", "p1", Set.of("sub2"), Set.of("ds2"));
        AtomicInteger loads1 = new AtomicInteger();
        AtomicInteger loads2 = new AtomicInteger();

        cache.getOrExecute(scopeDs1, McpToolType.SEARCH_METADATA, "search_tables_and_terms",
                Map.of("keywords", List.of("status")), java.time.ZoneOffset.UTC,
                () -> {
                    loads1.incrementAndGet();
                    return new TableListData(List.of(), List.of());
                });
        cache.getOrExecute(scopeDs2, McpToolType.SEARCH_METADATA, "search_tables_and_terms",
                Map.of("keywords", List.of("status")), java.time.ZoneOffset.UTC,
                () -> {
                    loads2.incrementAndGet();
                    return new TableListData(List.of(), List.of());
                });

        // 1. Failed index update must NOT evict L1 cache and must record FAILED sync status
        registry.record(SemanticRevisionRegistry.ObjectType.COLUMN_VALUE, "col-1", "ds1", null,
                "fp-before", "fp-after", SemanticRevisionRegistry.IndexSyncStatus.PENDING);
        boolean failed = registry.runIndexAndEvict(
                SemanticRevisionRegistry.ObjectType.COLUMN_VALUE, "col-1", "fp-after",
                MetadataIndexRefreshedEvent.forDatasource("ds1"),
                () -> {
                    order.add("index-fail");
                    throw new RuntimeException("ES unavailable");
                });
        assertThat(failed).isFalse();
        assertThat(order).containsExactly("index-fail");
        assertThat(registry.factsFor(SemanticRevisionRegistry.ObjectType.COLUMN_VALUE, "col-1").getLast().indexSyncStatus())
                .isEqualTo(SemanticRevisionRegistry.IndexSyncStatus.FAILED);

        // Cache entry for ds1 still hit (not evicted prematurely)
        cache.getOrExecute(scopeDs1, McpToolType.SEARCH_METADATA, "search_tables_and_terms",
                Map.of("keywords", List.of("status")), java.time.ZoneOffset.UTC,
                () -> {
                    loads1.incrementAndGet();
                    return new TableListData(List.of(), List.of());
                });
        assertThat(loads1.get()).isEqualTo(1);

        // 2. Successful index write runs BEFORE cache eviction and evicts only matching ds1 scope
        boolean ok = registry.runIndexAndEvict(
                SemanticRevisionRegistry.ObjectType.COLUMN_VALUE, "col-1", "fp-after",
                MetadataIndexRefreshedEvent.forDatasource("ds1"),
                () -> order.add("index-ok"));
        assertThat(ok).isTrue();
        assertThat(order).containsExactly("index-fail", "index-ok", "evict:ds1:null");
        assertThat(registry.factsFor(SemanticRevisionRegistry.ObjectType.COLUMN_VALUE, "col-1").getLast().indexSyncStatus())
                .isEqualTo(SemanticRevisionRegistry.IndexSyncStatus.SYNCED);

        cache.getOrExecute(scopeDs1, McpToolType.SEARCH_METADATA, "search_tables_and_terms",
                Map.of("keywords", List.of("status")), java.time.ZoneOffset.UTC,
                () -> {
                    loads1.incrementAndGet();
                    return new TableListData(List.of(), List.of());
                });
        cache.getOrExecute(scopeDs2, McpToolType.SEARCH_METADATA, "search_tables_and_terms",
                Map.of("keywords", List.of("status")), java.time.ZoneOffset.UTC,
                () -> {
                    loads2.incrementAndGet();
                    return new TableListData(List.of(), List.of());
                });
        assertThat(loads1.get()).isEqualTo(2);
        assertThat(loads2.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("long concept definitions hash to a 64-char SHA-256 fingerprint and differ on one trailing character")
    void longConceptDefinitionUsesFullSha256Fingerprint() {
        String baseDefinition = "生产线质量追溯口径说明：".repeat(20) + "尾句A";
        String changedDefinition = baseDefinition.substring(0, baseDefinition.length() - 1) + "B";
        assertThat(baseDefinition.length()).isGreaterThan(200);

        String base = OntologyService.conceptFingerprint(
                "concept-1", "subject-1", "FPY", "First-pass yield", baseDefinition,
                List.of("良率", "FPY"), "table-1", "id", "name");
        String reorderedSynonyms = OntologyService.conceptFingerprint(
                "concept-1", "subject-1", "FPY", "First-pass yield", baseDefinition,
                List.of("FPY", "良率"), "table-1", "id", "name");
        String changed = OntologyService.conceptFingerprint(
                "concept-1", "subject-1", "FPY", "First-pass yield", changedDefinition,
                List.of("良率", "FPY"), "table-1", "id", "name");

        assertThat(base).hasSize(64).matches("[0-9a-f]{64}");
        assertThat(reorderedSynonyms).isEqualTo(base);
        assertThat(changed).hasSize(64).matches("[0-9a-f]{64}");
        assertThat(changed).isNotEqualTo(base);

        ConceptPO concept = new ConceptPO();
        concept.setId("concept-1");
        concept.setSubjectId("subject-1");
        concept.setCode("FPY");
        concept.setName("First-pass yield");
        concept.setDescription(baseDefinition);
        concept.setSynonyms(List.of("良率", "FPY"));
        SubjectTablePO subjectTable = new SubjectTablePO();
        subjectTable.setTableId("table-1");
        concept.setSubjectTable(subjectTable);
        concept.setPrimaryKeyColumn("id");
        concept.setDisplayColumn("name");
        assertThat(OntologyService.conceptFingerprint(concept)).isEqualTo(base);

        SemanticRevisionRegistry registry = new SemanticRevisionRegistry(event -> { });
        registry.record(ObjectType.CONCEPT, "concept-1", null, "subject-1", "0", base, IndexSyncStatus.NOT_APPLICABLE);
        assertThat(registry.factsFor(ObjectType.CONCEPT, "concept-1").getLast().afterRef())
                .isEqualTo(base)
                .hasSize(64);
    }

    @Test
    @DisplayName("table update keeps metadata cache on index failure, surfaces a warning, and evicts metadata only after rebuild")
    void tableUpdateFailureKeepsMetadataCacheUntilRebuild() {
        ToolResultCache cache = new ToolResultCache();
        List<Object> published = new ArrayList<>();
        ApplicationEventPublisher publisher = event -> {
            published.add(event);
            if (event instanceof DatasourceRefreshedEvent refreshed) {
                cache.onDatasourceRefreshed(refreshed);
            } else if (event instanceof MetadataIndexRefreshedEvent refreshed) {
                cache.onMetadataIndexRefreshed(refreshed);
            }
        };
        SemanticRevisionRegistry registry = new SemanticRevisionRegistry(publisher);

        TableInfoDAO tableInfoDAO = mock(TableInfoDAO.class);
        SemanticSearchEngine semanticIndexService = mock(SemanticSearchEngine.class);
        doThrow(new RuntimeException("ES unavailable")).when(semanticIndexService).save(any());
        TableService tableService = new TableService(
            tableInfoDAO,
            mock(ColumnInfoDAO.class),
            mock(JdbcMetaService.class),
            semanticIndexService,
            mock(PermissionService.class),
            mock(TermRelationDAO.class),
            mock(TableRelationDAO.class),
            mock(TableForeignKeyDAO.class),
            mock(TableStructureSyncService.class),
            publisher,
            mock(SubjectTableDAO.class));
        ReflectionTestUtils.setField(tableService, "revisionRegistry", registry);

        String datasourceId = TestFixtures.TEST_DATASOURCE_ID;
        String tableId = TestFixtures.TEST_TABLE_ID;
        TableInfoPO table = TestFixtures.createTestTableInfoPO();
        when(tableInfoDAO.findById(tableId)).thenReturn(Optional.of(table));

        var scope = new ToolResultCache.Scope("svc1", 1, "u1", "p1", Set.of(), Set.of(datasourceId));
        AtomicInteger metadataLoads = new AtomicInteger();
        AtomicInteger sqlLoads = new AtomicInteger();
        ToolTestData metadata = new TableListData(List.of(), List.of());
        ToolTestData sql = new SqlExecution("select 1", List.of(StatementResult.select(
            List.of("c"), List.of(List.of(1)), false)), null);
        Map<String, Object> metadataArgs = Map.of("keywords", List.of("status"));
        Map<String, Object> sqlArgs = Map.of("data_source_id", datasourceId, "sql", "select 1");
        cache.getOrExecute(scope, McpToolType.LIST_TABLES, "list_tables", metadataArgs, ZoneOffset.UTC,
            () -> { metadataLoads.incrementAndGet(); return metadata; });
        cache.getOrExecute(scope, McpToolType.EXECUTE_SQL, "execute_sql", sqlArgs, ZoneOffset.UTC,
            () -> { sqlLoads.incrementAndGet(); return sql; });

        TableInfo update = new TableInfo();
        update.setAliases(List.of("orders"));
        update.setDescription("Order facts");

        String warning;
        try (var warnings = IndexSyncWarningContext.begin()) {
            tableService.updateTable(datasourceId, tableId, update);
            warning = warnings.summary();
        }

        verify(tableInfoDAO).saveAndFlush(table);
        assertThat(table.getDescription()).isEqualTo("Order facts");
        assertThat(published).containsExactly(DatasourceRefreshedEvent.nonMetadataOnly(datasourceId));
        var fact = registry.factsFor(ObjectType.TABLE, tableId).getLast();
        assertThat(fact.indexSyncStatus()).isEqualTo(IndexSyncStatus.FAILED);
        assertThat(fact.indexSyncError()).contains("ES unavailable");
        assertThat(warning).isEqualTo(IndexSyncWarningContext.INDEX_SYNC_FAILED)
            .doesNotContain("ES unavailable")
            .doesNotContain(tableId)
            .doesNotContain("RuntimeException");

        cache.getOrExecute(scope, McpToolType.LIST_TABLES, "list_tables", metadataArgs, ZoneOffset.UTC,
            () -> { metadataLoads.incrementAndGet(); return metadata; });
        cache.getOrExecute(scope, McpToolType.EXECUTE_SQL, "execute_sql", sqlArgs, ZoneOffset.UTC,
            () -> { sqlLoads.incrementAndGet(); return sql; });
        assertThat(metadataLoads.get()).isEqualTo(1);
        assertThat(sqlLoads.get()).isEqualTo(2);

        registry.markIndexedRebuilt(Map.of(ObjectType.TABLE, List.of(tableId)));

        assertThat(registry.factsFor(ObjectType.TABLE, tableId).getLast().indexSyncStatus())
            .isEqualTo(IndexSyncStatus.SYNCED);
        assertThat(published).containsExactly(
            DatasourceRefreshedEvent.nonMetadataOnly(datasourceId),
            MetadataIndexRefreshedEvent.fullRebuild());
        cache.getOrExecute(scope, McpToolType.LIST_TABLES, "list_tables", metadataArgs, ZoneOffset.UTC,
            () -> { metadataLoads.incrementAndGet(); return metadata; });
        cache.getOrExecute(scope, McpToolType.EXECUTE_SQL, "execute_sql", sqlArgs, ZoneOffset.UTC,
            () -> { sqlLoads.incrementAndGet(); return sql; });
        assertThat(metadataLoads.get()).isEqualTo(2);
        assertThat(sqlLoads.get()).isEqualTo(2);
    }

    @Test
    @DisplayName("runIndexAndEvict records an index sync warning when the index update fails")
    void runIndexAndEvictRecordsWarningOnFailure() {
        SemanticRevisionRegistry registry = new SemanticRevisionRegistry(event -> { });
        registry.record(ObjectType.TABLE, "t1", "ds1", null, "old", "new", IndexSyncStatus.PENDING);

        String warning;
        try (var warnings = IndexSyncWarningContext.begin()) {
            boolean ok = registry.runIndexAndEvict(
                ObjectType.TABLE, "t1", "new",
                MetadataIndexRefreshedEvent.forDatasource("ds1"),
                () -> { throw new IllegalStateException("boom"); });
            assertThat(ok).isFalse();
            warning = warnings.summary();
        }

        assertThat(warning).isEqualTo(IndexSyncWarningContext.INDEX_SYNC_FAILED)
            .doesNotContain("boom")
            .doesNotContain("IllegalStateException")
            .doesNotContain("t1");
        var fact = registry.factsFor(ObjectType.TABLE, "t1").getLast();
        assertThat(fact.indexSyncStatus()).isEqualTo(IndexSyncStatus.FAILED);
        assertThat(fact.indexSyncError()).contains("boom");
    }

    @Test
    @DisplayName("markObjectSyncFailed records an index sync warning for rebuild failures")
    void markObjectSyncFailedRecordsWarning() {
        SemanticRevisionRegistry registry = new SemanticRevisionRegistry(event -> { });
        registry.record(ObjectType.COLUMN_VALUE, "col-a", "ds1", null, "old", "new", IndexSyncStatus.PENDING);

        String warning;
        try (var warnings = IndexSyncWarningContext.begin()) {
            registry.markObjectSyncFailed(ObjectType.COLUMN_VALUE, "col-a", "ES unavailable");
            warning = warnings.summary();
        }

        assertThat(warning).isEqualTo(IndexSyncWarningContext.INDEX_SYNC_FAILED)
            .doesNotContain("ES unavailable")
            .doesNotContain("col-a");
        var fact = registry.factsFor(ObjectType.COLUMN_VALUE, "col-a").getLast();
        assertThat(fact.indexSyncStatus()).isEqualTo(IndexSyncStatus.FAILED);
        assertThat(fact.indexSyncError()).contains("ES unavailable");
    }

    @Test
    @DisplayName("concept relation and table relation fingerprints are deterministic 64-char SHA-256 hashes")
    void relationFingerprintsAreDeterministicSha256() {
        TableRelationPO po = new TableRelationPO();
        po.setId("rel-1");
        po.setSubjectId("subject-1");
        po.setFactTableId("fact-1");
        po.setFactColumn("order_id");
        po.setDimensionTableId("dim-1");
        po.setDimensionColumn("id");
        po.setCardinality("MANY_TO_ONE");
        po.setOwner("alice");
        po.setRevision(3);

        String fingerprint = TableRelationService.relationFingerprint(po);
        assertThat(fingerprint).hasSize(64).matches("[0-9a-f]{64}");
        assertThat(TableRelationService.relationFingerprint(
                "rel-1", "subject-1", "fact-1", "order_id", "dim-1", "id", "MANY_TO_ONE", "alice", 3))
                .isEqualTo(fingerprint);
        assertThat(TableRelationService.relationFingerprint(new McpServiceSnapshot.TableRelationDraft(
                "subject-1", "fact-1", "ds-1", "public", "orders", "order_id",
                "dim-1", "ds-1", "public", "customers", "id",
                "MANY_TO_ONE", "alice", 3, "rel-1", false, false)))
                .isEqualTo(fingerprint);

        po.setOwner("bob");
        assertThat(TableRelationService.relationFingerprint(po)).isNotEqualTo(fingerprint);

        ConceptRelationPO relation = new ConceptRelationPO();
        relation.setId("cr-1");
        relation.setSubjectId("subject-1");
        relation.setFromConceptId("c1");
        relation.setToConceptId("c2");
        relation.setName("places");
        relation.setCardinality(ConceptRelation.Cardinality.MANY_TO_ONE);
        relation.setDescription("d".repeat(250));
        relation.setTableRelationId("rel-1");
        String relationFingerprint = OntologyService.conceptRelationFingerprint(relation);
        assertThat(relationFingerprint).hasSize(64).matches("[0-9a-f]{64}");
        assertThat(OntologyService.conceptRelationFingerprint(
                "cr-1", "subject-1", "c1", "c2", "places", "MANY_TO_ONE", "d".repeat(250), "rel-1"))
                .isEqualTo(relationFingerprint);
        relation.setDescription("d".repeat(249) + "x");
        assertThat(OntologyService.conceptRelationFingerprint(relation)).isNotEqualTo(relationFingerprint);
    }

    @Test
    @DisplayName("object-scoped rebuild promotes only matching facts and leaves unrelated datasource facts untouched")
    void objectScopedRebuildMarksOnlyTargetObject() {
        List<MetadataIndexRefreshedEvent> evicted = new ArrayList<>();
        SemanticRevisionRegistry registry = new SemanticRevisionRegistry(event -> {
            if (event instanceof MetadataIndexRefreshedEvent refreshed) {
                evicted.add(refreshed);
            }
        });
        registry.record(ObjectType.COLUMN_VALUE, "col-a", "ds1", null, "old-a", "new-a", IndexSyncStatus.PENDING);
        registry.record(ObjectType.COLUMN_VALUE, "col-b", "ds1", null, "old-b", "new-b", IndexSyncStatus.FAILED);
        registry.record(ObjectType.TABLE, "tbl-1", "ds1", null, "old-t", "new-t", IndexSyncStatus.FAILED);
        registry.record(ObjectType.COLUMN, "col-x", "ds1", null, "old-x", "new-x", IndexSyncStatus.FAILED);

        registry.markObjectRebuilt(ObjectType.COLUMN_VALUE, "col-a", "ds1");

        assertThat(registry.factsFor(ObjectType.COLUMN_VALUE, "col-a").getLast().indexSyncStatus())
                .isEqualTo(IndexSyncStatus.SYNCED);
        assertThat(registry.factsFor(ObjectType.COLUMN_VALUE, "col-b").getLast().indexSyncStatus())
                .isEqualTo(IndexSyncStatus.FAILED);
        assertThat(registry.factsFor(ObjectType.TABLE, "tbl-1").getLast().indexSyncStatus())
                .isEqualTo(IndexSyncStatus.FAILED);
        assertThat(registry.factsFor(ObjectType.COLUMN, "col-x").getLast().indexSyncStatus())
                .isEqualTo(IndexSyncStatus.FAILED);
        assertThat(evicted).containsExactly(MetadataIndexRefreshedEvent.forDatasource("ds1"));

        Instant before = Instant.now().minusSeconds(1);
        var matched = registry.findMatchingAfter(ObjectType.COLUMN_VALUE, "col-b", "new-b", before);
        assertThat(matched).isNotNull();
        assertThat(matched.indexSyncStatus()).isEqualTo(IndexSyncStatus.FAILED);
        assertThat(registry.findMatchingAfter(ObjectType.COLUMN_VALUE, "col-b", "missing-ref", before)).isNull();
    }
}
