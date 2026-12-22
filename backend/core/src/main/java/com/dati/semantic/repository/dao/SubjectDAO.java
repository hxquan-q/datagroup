package com.dati.semantic.repository.dao;

import com.dati.semantic.repository.po.SubjectPO;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface SubjectDAO extends JpaRepository<SubjectPO, String> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM SubjectPO s WHERE s.id = :id")
    Optional<SubjectPO> lockById(@Param("id") String id);

    List<SubjectPO> findByDatasourceId(String datasourceId);

    @Query("""
            SELECT s FROM SubjectPO s
            WHERE locate(lower(:keyword), lower(s.id)) = 1
               OR locate(lower(:keyword), lower(s.name)) > 0
               OR locate(lower(:keyword), lower(cast(s.aliases as String))) > 0
            """)
    Page<SubjectPO> findByKeyword(@Param("keyword") String keyword, Pageable pageable);

    @Query("""
            SELECT s FROM SubjectPO s
            WHERE (locate(lower(:keyword), lower(s.id)) = 1
                   OR locate(lower(:keyword), lower(s.name)) > 0
                   OR locate(lower(:keyword), lower(cast(s.aliases as String))) > 0)
              AND (s.createdBy = :userId
                   OR EXISTS (SELECT 1 FROM ResourceAclPO a
                              WHERE a.resourceType = 'SUBJECT'
                                AND a.resourceId = s.id
                                AND ((a.principalType = 'USER' AND a.principalId = :userId)
                                     OR (a.principalType = 'GROUP' AND a.principalId IN :groupIds))))
            """)
    Page<SubjectPO> findByKeywordAndAccessible(@Param("keyword") String keyword,
                                               @Param("userId") String userId,
                                               @Param("groupIds") Collection<String> groupIds,
                                               Pageable pageable);

    @Query("SELECT s.createdAt FROM SubjectPO s")
    List<Instant> findAllCreatedAt();

    @Query("""
            SELECT s.createdAt FROM SubjectPO s
            WHERE s.createdBy = :userId
               OR EXISTS (SELECT 1 FROM ResourceAclPO a
                          WHERE a.resourceType = 'SUBJECT'
                            AND a.resourceId = s.id
                            AND ((a.principalType = 'USER' AND a.principalId = :userId)
                                 OR (a.principalType = 'GROUP' AND a.principalId IN :groupIds)))
            """)
    List<Instant> findAccessibleCreatedAt(@Param("userId") String userId,
                                          @Param("groupIds") Collection<String> groupIds);

    @Query("""
            SELECT s FROM SubjectPO s
            WHERE s.createdBy = :userId
               OR EXISTS (SELECT 1 FROM ResourceAclPO a
                          WHERE a.resourceType = 'SUBJECT'
                            AND a.resourceId = s.id
                            AND ((a.principalType = 'USER' AND a.principalId = :userId)
                                 OR (a.principalType = 'GROUP' AND a.principalId IN :groupIds)))
            """)
    Page<SubjectPO> findAllAccessible(@Param("userId") String userId,
                                      @Param("groupIds") Collection<String> groupIds,
                                      Pageable pageable);
}
