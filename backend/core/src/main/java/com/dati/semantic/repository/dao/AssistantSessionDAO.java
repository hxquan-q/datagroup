package com.dati.semantic.repository.dao;

import com.dati.semantic.repository.po.AssistantSessionPO;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

@Repository
public interface AssistantSessionDAO extends JpaRepository<AssistantSessionPO, String> {
    Optional<AssistantSessionPO> findByIdAndCreatedBy(String id, String createdBy);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from AssistantSessionPO s where s.id = :id and s.createdBy = :createdBy")
    Optional<AssistantSessionPO> lockOwned(String id, String createdBy);
    List<AssistantSessionPO> findByCreatedByOrderByUpdatedAtDesc(String createdBy);

    @Query("select s from AssistantSessionPO s where s.createdBy = :createdBy"
        + " and exists (select 1 from AssistantMessagePO m where m.sessionId = s.id)"
        + " order by s.updatedAt desc")
    List<AssistantSessionPO> findNonEmptyByCreatedByOrderByUpdatedAtDesc(@Param("createdBy") String createdBy);

}
