package com.dati.semantic.repository.dao;

import com.dati.semantic.repository.po.ConceptPO;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ConceptDAO extends JpaRepository<ConceptPO, String> {
    @EntityGraph(attributePaths = "subjectTable")
    List<ConceptPO> findBySubjectId(String subjectId);

    @EntityGraph(attributePaths = "subjectTable")
    List<ConceptPO> findBySubjectIdIn(Collection<String> subjectIds);

    @EntityGraph(attributePaths = "subjectTable")
    Page<ConceptPO> findBySubjectId(String subjectId, Pageable pageable);

    Optional<ConceptPO> findBySubjectIdAndCode(String subjectId, String code);

    @EntityGraph(attributePaths = "subjectTable")
    Optional<ConceptPO> findByIdAndSubjectId(String id, String subjectId);

    boolean existsByIdAndSubjectId(String id, String subjectId);
}
