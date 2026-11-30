package com.dati.semantic.repository.mapper;

import com.dati.datasource.repository.po.ColumnInfoPO;
import com.dati.datasource.repository.po.ColumnValuePO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.semantic.domain.SemanticEntityType;
import com.dati.semantic.repository.po.MetricPO;
import com.dati.semantic.search.EntityReference;
import com.dati.semantic.search.SemanticSearchDocument;
import com.dati.semantic.repository.po.SubjectPO;
import com.dati.semantic.repository.po.TermPO;

import java.util.ArrayList;
import java.util.List;

public final class SemanticDocumentMapper {

    private SemanticDocumentMapper() {
    }

    public static SemanticSearchDocument fromSubject(SubjectPO subject) {
        return SemanticSearchDocument.builder()
                .id("subject:" + subject.getId())
                .type(SemanticEntityType.SUBJECT)
                .keywords(keywords(subject.getName(), subject.getAliases()))
                .description(subject.getDescription())
                .entity(EntityReference.builder().subjectId(subject.getId()).build())
                .build();
    }

    public static SemanticSearchDocument fromTerm(TermPO term) {
        return SemanticSearchDocument.builder()
                .id("term:" + term.getId())
                .type(SemanticEntityType.TERM)
                .keywords(keywords(term.getName(), term.getAliases()))
                .description(term.getDescription())
                .entity(EntityReference.builder().subjectId(term.getSubjectId()).build())
                .build();
    }

    public static SemanticSearchDocument fromTable(TableInfoPO table) {
        return SemanticSearchDocument.builder()
                .id("table:" + table.getId())
                .type(SemanticEntityType.TABLE)
                .keywords(keywords(table.getName(), table.getAliases()))
                .description(table.getDescription())
                .entity(tableReference(table).build())
                .build();
    }

    public static SemanticSearchDocument fromMetric(MetricPO metric) {
        var names = new ArrayList<>(keywords(metric.getName(), metric.getAliases()));
        if (metric.getCode() != null && !names.contains(metric.getCode())) names.add(metric.getCode());
        return SemanticSearchDocument.builder()
                .id("metric:" + metric.getId())
                .type(SemanticEntityType.METRIC)
                .keywords(names)
                .description(metric.getDescription())
                .entity(EntityReference.builder().subjectId(metric.getSubjectId()).build())
                .build();
    }

    public static SemanticSearchDocument fromField(TableInfoPO table, ColumnInfoPO field) {
        return SemanticSearchDocument.builder()
                .id("field:" + field.getId())
                .type(SemanticEntityType.FIELD)
                .keywords(keywords(field.getName(), field.getAliases()))
                .description(field.getDescription())
                .entity(tableReference(table).field(field.getName()).build())
                .build();
    }

    public static SemanticSearchDocument fromFieldValue(ColumnInfoPO field, ColumnValuePO value) {
        return SemanticSearchDocument.builder()
                .id(value.getId())
                .type(SemanticEntityType.FIELD_VALUE)
                .keywords(keywords(value.getValue(), value.getSynonyms()))
                .entity(EntityReference.builder()
                        .datasourceId(value.getDataSourceId())
                        .tableId(value.getTableId())
                        .field(field.getName())
                        .build())
                .build();
    }

    private static EntityReference.EntityReferenceBuilder tableReference(TableInfoPO table) {
        return EntityReference.builder()
                .datasourceId(table.getDataSourceId())
                .tableId(table.getId())
                .tableName(table.getName());
    }

    private static List<String> keywords(String name, List<String> aliases) {
        List<String> keywords = new ArrayList<>();
        keywords.add(name);
        if (aliases != null) {
            keywords.addAll(aliases);
        }
        return keywords.stream().distinct().toList();
    }
}
