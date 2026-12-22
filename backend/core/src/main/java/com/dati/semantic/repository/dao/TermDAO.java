package com.dati.semantic.repository.dao;

import com.dati.semantic.repository.po.TermPO;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface TermDAO extends JpaRepository<TermPO, String> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT t FROM TermPO t WHERE t.id = :id")
    Optional<TermPO> lockById(String id);

    boolean existsBySubjectIdAndName(String subjectId, String name);

    List<TermPO> findTop2BySubjectIdAndName(String subjectId, String name);

    Page<TermPO> findBySubjectId(String subjectId, Pageable pageable);

    List<TermPO> findBySubjectId(String subjectId);

    @Query("""
            SELECT t FROM TermPO t
            WHERE t.subjectId IN :subjectIds
            AND (:token = '' OR locate(:token, lower(t.name)) > 0
                 OR locate(:token, lower(t.description)) > 0
                 OR locate(:token, lower(cast(t.aliases as String))) > 0)
            ORDER BY t.subjectId, t.id
            """)
    List<TermPO> searchAssistantCatalog(@Param("subjectIds") Collection<String> subjectIds,
                                        @Param("token") String token,
                                        Pageable pageable);

    List<TermPO> findBySubjectIdIn(java.util.Collection<String> subjectIds);

    void deleteBySubjectId(String subjectId);

    @Query("""
            SELECT t FROM TermPO t
            WHERE t.subjectId = :subjectId
            AND (locate(lower(:keyword), lower(t.name)) > 0
                 OR locate(lower(:keyword), lower(cast(t.aliases as String))) > 0)
            """)
    Page<TermPO> findBySubjectIdAndKeyword(@Param("subjectId") String subjectId,
                                           @Param("keyword") String keyword,
                                           Pageable pageable);
}
