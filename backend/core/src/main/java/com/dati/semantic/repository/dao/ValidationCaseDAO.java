package com.dati.semantic.repository.dao;

import com.dati.semantic.domain.model.ValidationPublishEvidence;
import com.dati.semantic.repository.po.ValidationCasePO;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface ValidationCaseDAO extends JpaRepository<ValidationCasePO, String> {
    Page<ValidationCasePO> findBySubjectId(String subjectId, Pageable pageable);
    List<ValidationCasePO> findBySubjectId(String subjectId);
    List<ValidationCasePO> findBySubjectIdIn(List<String> subjectIds);

    interface PublicationEvidenceRow extends ValidationPublishEvidence {}

    @Query("""
            SELECT item.id AS id, item.subjectId AS subjectId, item.metricId AS metricId,
                   item.baselineMetricId AS baselineMetricId, item.name AS name, item.assertionType AS assertionType,
                   item.lastStatus AS lastStatus, item.lastMetricRevision AS lastMetricRevision,
                   item.lastBaselineMetricRevision AS lastBaselineMetricRevision, item.lastEvidence AS lastEvidence
            FROM ValidationCasePO item
            WHERE item.subjectId IN :subjectIds AND item.enabled = true
            """)
    List<PublicationEvidenceRow> findEnabledPublicationEvidence(@Param("subjectIds") List<String> subjectIds);

    void deleteBySubjectId(String subjectId);
    void deleteByMetricId(String metricId);
}
