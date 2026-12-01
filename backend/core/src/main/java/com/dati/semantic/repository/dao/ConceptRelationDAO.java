package com.dati.semantic.repository.dao;

import com.dati.semantic.repository.po.ConceptRelationPO;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ConceptRelationDAO extends JpaRepository<ConceptRelationPO, String> {
    List<ConceptRelationPO> findBySubjectId(String subjectId);

    List<ConceptRelationPO> findBySubjectIdIn(Collection<String> subjectIds);

    Page<ConceptRelationPO> findBySubjectId(String subjectId, Pageable pageable);

    Optional<ConceptRelationPO> findByIdAndSubjectId(String id, String subjectId);

    List<ConceptRelationPO> findByTableRelationIdOrderByNameAscIdAsc(String tableRelationId);

    boolean existsByFromConceptIdOrToConceptId(String fromConceptId, String toConceptId);
}
