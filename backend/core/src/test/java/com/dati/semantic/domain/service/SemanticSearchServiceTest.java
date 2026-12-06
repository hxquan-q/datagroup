package com.dati.semantic.domain.service;

import com.dati.semantic.search.SemanticSearchEngine;
import com.dati.datasource.domain.model.ColumnDef;
import com.dati.datasource.domain.service.DataSourceService;
import com.dati.datasource.domain.service.TableMetadataService;
import com.dati.datasource.domain.service.TableMetadataService.TableMeta;
import com.dati.semantic.domain.SemanticEntityType;
import com.dati.semantic.repository.dao.TermRelationDAO;
import com.dati.semantic.search.EntityReference;
import com.dati.semantic.search.SemanticSearchDocument;
import com.dati.semantic.repository.po.TermRelationPO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("SemanticSearchService unit tests")
class SemanticSearchServiceTest {

    @InjectMocks
    private SemanticSearchService service;

    @Mock
    private SemanticSearchEngine semanticIndexService;
    @Mock
    private TermRelationDAO termRelationDAO;
    @Mock
    private TableMetadataService tableMetadataService;
    @Mock
    private DataSourceService dataSourceService;
    @Mock
    private TermService termService;

    @Test
    @DisplayName("Resolves all term hits to tables in one relation lookup")
    void batchesTermRelationLookups() {
        var keywords = List.of("revenue");
        var subjects = List.of("subject-1");
        when(semanticIndexService.searchMetadata(keywords, List.of(), subjects, List.of(), 20))
                .thenReturn(List.of(termDoc("one"), termDoc("two")));
        var first = new TermRelationPO();
        first.setTermId("one");
        first.setTableId("t1");
        var second = new TermRelationPO();
        second.setTermId("two");
        second.setTableId("t2");
        when(termRelationDAO.findByTermIdIn(Set.of("one", "two"))).thenReturn(List.of(first, second));
        when(tableMetadataService.getTableMetasByIds(Set.of("t1", "t2")))
                .thenReturn(List.of(meta("t1", "orders", List.of()), meta("t2", "refunds", List.of())));
        when(dataSourceService.getDataSourceBriefs(Set.of("ds-1"))).thenReturn(Map.of());

        var result = service.search(keywords, List.of(), subjects, List.of(), 20);

        assertThat(result.dataSources()).singleElement().satisfies(group ->
                assertThat(group.tables()).extracting(TableMeta::tableName).containsExactly("orders", "refunds"));
        verify(termRelationDAO).findByTermIdIn(Set.of("one", "two"));
        verifyNoMoreInteractions(termRelationDAO);
    }

    @Test
    @DisplayName("Tables list only columns matched by a column, value, or column-level term hit")
    void listsOnlyMatchedColumns() {
        var keywords = List.of("customer");
        var field = SemanticSearchDocument.builder().type(SemanticEntityType.FIELD)
                .entity(EntityReference.builder().tableId("t1").field("customer_id").build()).build();
        var table = SemanticSearchDocument.builder().type(SemanticEntityType.TABLE)
                .entity(EntityReference.builder().tableId("t3").build()).build();
        when(semanticIndexService.searchMetadata(keywords, List.of(), List.of(), List.of(), 20))
                .thenReturn(List.of(field, valueDoc("t1", "city", "Paris"), termDoc("one"), table));
        var relation = new TermRelationPO();
        relation.setTermId("one");
        relation.setTableId("t2");
        relation.setFieldName("buyer");
        when(termRelationDAO.findByTermIdIn(Set.of("one"))).thenReturn(List.of(relation));
        when(tableMetadataService.getTableMetasByIds(Set.of("t1", "t3", "t2"))).thenReturn(List.of(
                meta("t1", "orders", List.of(col("id", List.of()), col("customer_id", List.of()), col("city", List.of("Rome")))),
                meta("t2", "refunds", List.of(col("id", List.of()), col("buyer", List.of()))),
                meta("t3", "customers", List.of(col("id", List.of())))));
        when(dataSourceService.getDataSourceBriefs(Set.of("ds-1"))).thenReturn(Map.of());

        var tables = service.search(keywords, List.of(), List.of(), List.of(), 20).dataSources().getFirst().tables();

        assertThat(tables).extracting(TableMeta::tableName).containsExactly("orders", "refunds", "customers");
        assertThat(tables.get(0).columns()).extracting(ColumnDef::name).containsExactly("customer_id", "city");
        assertThat(tables.get(0).columns().get(1).sampleValues()).containsExactly("Paris", "Rome");
        assertThat(tables.get(1).columns()).extracting(ColumnDef::name).containsExactly("buyer");
        assertThat(tables.get(2).columns()).isEmpty();
    }

    @Test
    @DisplayName("Preserves subject matches before endpoint matches with one table hydration")
    void batchesEndpointSearchWithoutChangingMatchPrecedence() {
        var keywords = List.of("Buyer");
        var subjects = List.of("subject-1");
        var endpoints = List.of("t1", "t2");
        when(semanticIndexService.searchRelationEndpoints(keywords, subjects, endpoints))
                .thenReturn(List.of(List.of(termDoc("one"), valueDoc("t1", "name", "Subject match")),
                        List.of(valueDoc("t1", "name", "Endpoint match"), valueDoc("t2", "name", "Other match"))));
        var relation = new TermRelationPO();
        relation.setTermId("one");
        relation.setTableId("outside");
        when(termRelationDAO.findByTermIdIn(Set.of("one"))).thenReturn(List.of(relation));
        when(tableMetadataService.getTableMetasByIds(Set.copyOf(endpoints)))
                .thenReturn(List.of(meta("t1", "orders", List.of(col("name", List.of()))),
                        meta("t2", "refunds", List.of(col("name", List.of())))));

        assertThat(service.searchRelationEndpoints(keywords, subjects, endpoints))
                .extracting(table -> table.columns().getFirst().sampleValues())
                .containsExactly(List.of("Subject match"), List.of("Other match"));
        verify(semanticIndexService).searchRelationEndpoints(keywords, subjects, endpoints);
        verify(tableMetadataService).getTableMetasByIds(Set.copyOf(endpoints));
        verify(termRelationDAO).findByTermIdIn(Set.of("one"));
        verifyNoMoreInteractions(semanticIndexService, tableMetadataService, termRelationDAO);
    }

    private static SemanticSearchDocument termDoc(String id) {
        return SemanticSearchDocument.builder()
                .id("term:" + id)
                .type(SemanticEntityType.TERM)
                .entity(EntityReference.builder().subjectId("subject-1").build())
                .build();
    }

    // ── helpers ──

    private static SemanticSearchDocument valueDoc(String tableId, String field, String value) {
        return SemanticSearchDocument.builder()
                .type(SemanticEntityType.FIELD_VALUE)
                .entity(EntityReference.builder().tableId(tableId).field(field).build())
                .keywords(List.of(value))
                .build();
    }

    private static ColumnDef col(String name, List<String> sampleValues) {
        return new ColumnDef(name, "varchar", null, List.of(), sampleValues);
    }

    private static TableMeta meta(String tableId, String tableName, List<ColumnDef> columns) {
        return new TableMeta(tableId, "public", tableName, null, List.of(), "ds-1", columns);
    }

    @Test
    @DisplayName("matched values (< 5) placed first, random values fill up to 5")
    void matchedValuesLeadAndRandomFill() {
        List<SemanticSearchDocument> docs = List.of(
                valueDoc("t1", "name", "Alice"),
                valueDoc("t1", "name", "Bob"));
        List<TableMeta> metas = List.of(
                meta("t1", "users", List.of(
                        col("id", List.of("1", "2", "3", "4", "5")),
                        col("name", List.of("Charlie", "Eve", "David", "Frank", "Grace")))));

        List<TableMeta> result = service.mergeWithMatches(metas, docs);

        assertThat(result).hasSize(1);
        ColumnDef nameCol = result.getFirst().columns().get(1);
        assertThat(nameCol.sampleValues())
                .containsExactly("Alice", "Bob", "Charlie", "Eve", "David");
        // id 列不变
        ColumnDef idCol = result.getFirst().columns().getFirst();
        assertThat(idCol.sampleValues()).containsExactly("1", "2", "3", "4", "5");
    }

    @Test
    @DisplayName("matched values (>= 5) drop random values, keep matches only")
    void matchedValuesOverFiveDiscardRandom() {
        List<SemanticSearchDocument> docs = List.of(
                valueDoc("t1", "status", "A"), valueDoc("t1", "status", "B"),
                valueDoc("t1", "status", "C"), valueDoc("t1", "status", "D"),
                valueDoc("t1", "status", "E"), valueDoc("t1", "status", "F"));
        List<TableMeta> metas = List.of(
                meta("t1", "orders", List.of(col("status", List.of("X", "Y", "Z")))));

        List<TableMeta> result = service.mergeWithMatches(metas, docs);

        assertThat(result.getFirst().columns().getFirst().sampleValues())
                .containsExactly("A", "B", "C", "D", "E", "F");
    }

    @Test
    @DisplayName("keeps values unchanged when no match")
    void noMatchesUnchanged() {
        List<TableMeta> metas = List.of(
                meta("t1", "users", List.of(col("id", List.of("1", "2", "3", "4", "5")))));

        List<TableMeta> result = service.mergeWithMatches(metas, List.of());

        assertThat(result.getFirst().columns().getFirst().sampleValues())
                .containsExactly("1", "2", "3", "4", "5");
    }

    @Test
    @DisplayName("matched values from multiple tables merged separately")
    void multipleTablesEachOwnMatches() {
        List<SemanticSearchDocument> docs = List.of(
                valueDoc("t1", "name", "Alice"),
                valueDoc("t2", "type", "VIP"));
        List<TableMeta> metas = List.of(
                meta("t1", "users", List.of(col("name", List.of("X", "Y", "Z", "W", "Q")))),
                meta("t2", "orders", List.of(col("type", List.of("A", "B", "C", "D", "E")))));

        List<TableMeta> result = service.mergeWithMatches(metas, docs);

        assertThat(result.get(0).columns().getFirst().sampleValues())
                .startsWith("Alice");
        assertThat(result.get(1).columns().getFirst().sampleValues())
                .startsWith("VIP");
    }
}
