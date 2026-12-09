package com.dati.datasource.domain.service;

import com.dati.datasource.repository.dao.ColumnInfoDAO;
import com.dati.datasource.repository.dao.ColumnValueDAO;
import com.dati.semantic.domain.SemanticEntityType;
import com.dati.semantic.repository.mapper.SemanticDocumentMapper;
import com.dati.semantic.search.SemanticSearchEngine;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ColumnValueIndex {
    private final ColumnInfoDAO columns;
    private final ColumnValueDAO values;
    private final SemanticSearchEngine search;

    /** Serializes replacements for one field and reads its latest committed values. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void refresh(String columnId) {
        columns.lockById(columnId).ifPresent(column -> {
            var documents = values.findByColumnId(columnId).stream()
                .map(value -> SemanticDocumentMapper.fromFieldValue(column, value)).toList();
            search.deleteByTableFieldAndType(column.getTableId(), column.getName(), SemanticEntityType.FIELD_VALUE);
            search.saveBatch(documents);
        });
    }
}
