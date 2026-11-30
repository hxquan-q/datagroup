package com.dati.semantic;

import com.dati.semantic.domain.SemanticEntityType;
import com.dati.semantic.search.EmbeddedSemanticSearchEngine;
import com.dati.semantic.search.EntityReference;
import com.dati.semantic.search.SemanticSearchDocument;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class EmbeddedSemanticSearchEngineTest {
    private final EmbeddedSemanticSearchEngine engine = new EmbeddedSemanticSearchEngine();

    @Test
    void searchesMetricAndTermAliasesInScopeAndReplacesAndDeletesDocuments() {
        var term = document("term", SemanticEntityType.TERM, "a", "发货周期");
        var metric = document("metric", SemanticEntityType.METRIC, "b", "发货时效");
        engine.saveBatch(List.of(term, metric));

        assertThat(engine.searchMetadata(List.of("发货"), List.of(), List.of("a"), List.of(), 10))
                .extracting(SemanticSearchDocument::getId).containsExactly("term");
        assertThat(engine.search("b", "发货", Set.of(SemanticEntityType.METRIC), 10))
                .extracting(SemanticSearchDocument::getId).containsExactly("metric");
        assertThat(engine.searchMetadata(List.of("发货"), List.of(), List.of("b"), List.of(), 10)).isEmpty();
        assertThat(engine.searchMetadata(List.of("发货"), List.of(), List.of(), List.of(), 10)).isEmpty();

        term.setKeywords(List.of("Delivery"));
        engine.save(term);
        assertThat(engine.searchMetadata(List.of("发货"), List.of(), List.of("a"), List.of(), 10)).isEmpty();
        assertThat(engine.searchMetadata(List.of("DELIVERY"), List.of(), List.of("a"), List.of(), 10)).hasSize(1);
        engine.deleteByEntity_SubjectId("a");
        assertThat(engine.searchMetadata(List.of("Delivery"), List.of(), List.of("a"), List.of(), 10)).isEmpty();
        engine.reset();
        assertThat(engine.search("b", "发货", Set.of(SemanticEntityType.METRIC), 10)).isEmpty();
    }

    @Test
    void pagesMatchingFieldValuesAndKeepsOtherFieldsOnDelete() {
        var a = fieldValue("a", "state", "Active");
        var b = fieldValue("b", "state", "Activated");
        var c = fieldValue("c", "status", "Active");
        engine.rebuildBatch(List.of(a, b, c));

        var page = engine.findByTableFieldAndTypePaginated("table", "state", SemanticEntityType.FIELD_VALUE,
                "acti", PageRequest.of(1, 1));
        assertThat(page.getTotalElements()).isEqualTo(2);
        assertThat(page.getContent()).extracting(SemanticSearchDocument::getId).containsExactly("b");
        engine.deleteByTableFieldAndType("table", "state", SemanticEntityType.FIELD_VALUE);
        assertThat(engine.findByTableIdAndType("table", SemanticEntityType.FIELD_VALUE, 5))
                .extracting(SemanticSearchDocument::getId).containsExactly("c");
    }

    private static SemanticSearchDocument document(String id, SemanticEntityType type, String subject, String keyword) {
        return SemanticSearchDocument.builder().id(id).type(type).keywords(List.of(keyword))
                .entity(EntityReference.builder().subjectId(subject).build()).build();
    }

    private static SemanticSearchDocument fieldValue(String id, String field, String value) {
        return SemanticSearchDocument.builder().id(id).type(SemanticEntityType.FIELD_VALUE).keywords(List.of(value))
                .entity(EntityReference.builder().tableId("table").field(field).build()).build();
    }
}
