package com.dati.semantic.domain.service;

import com.dati.datasource.repository.dao.ColumnInfoDAO;
import com.dati.datasource.repository.dao.ColumnValueDAO;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.repository.po.ColumnInfoPO;
import com.dati.datasource.repository.po.ColumnValuePO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.semantic.repository.dao.MetricDAO;
import com.dati.semantic.repository.dao.SubjectDAO;
import com.dati.semantic.repository.dao.TermDAO;
import com.dati.semantic.repository.po.MetricPO;
import com.dati.semantic.repository.po.SubjectPO;
import com.dati.semantic.repository.po.TermPO;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityNotFoundException;
import jakarta.persistence.LockModeType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Acquires pessimistic write locks on the real metadata rows touched by a workbook import. New values lock their
 * parent column and new terms lock their parent subject, serializing them with manual add paths that share these
 * lock methods.
 */
@Component
@RequiredArgsConstructor
public class SemanticWorkbookLock {

    private final SubjectDAO subjects;
    private final TableInfoDAO tables;
    private final ColumnInfoDAO columns;
    private final ColumnValueDAO values;
    private final TermDAO terms;
    private final MetricDAO metrics;
    private final EntityManager persistence;

    public SubjectPO lockSubject(String subjectId) {
        return lock(subjects.findById(subjectId).orElseThrow(() -> missing("subject")));
    }

    public TableInfoPO lockTable(String tableId) {
        return lock(tables.findById(tableId).orElseThrow(() -> missing("table")));
    }

    public ColumnInfoPO lockColumn(String columnId) {
        return lock(columns.findById(columnId).orElseThrow(() -> missing("column")));
    }

    public ColumnValuePO lockValue(String valueId) {
        return lock(values.findById(valueId).orElseThrow(() -> missing("column value")));
    }

    public TermPO lockTerm(String termId) {
        return lock(terms.findById(termId).orElseThrow(() -> missing("term")));
    }

    public MetricPO lockMetric(String metricId) {
        return lock(metrics.findById(metricId).orElseThrow(() -> missing("metric")));
    }

    /** Detaches cached entities after locks are held so subsequent reads observe committed rows. */
    public void resetPersistenceContext() {
        persistence.clear();
    }

    private <T> T lock(T entity) {
        persistence.refresh(entity, LockModeType.PESSIMISTIC_WRITE);
        return entity;
    }

    private static EntityNotFoundException missing(String kind) {
        return new EntityNotFoundException("Locked " + kind + " row is missing");
    }
}
