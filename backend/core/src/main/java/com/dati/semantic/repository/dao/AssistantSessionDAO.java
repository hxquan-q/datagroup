package com.dati.semantic.repository.dao;

import com.dati.semantic.domain.model.AssistantMode;
import com.dati.semantic.repository.po.AssistantSessionPO;
import com.dati.semantic.repository.po.AssistantMessagePO;
import com.dati.semantic.repository.po.AssistantProposalPO;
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

    interface ConversationRow {
        AssistantSessionPO getConversation();
        AssistantMessagePO getMessage();
        AssistantProposalPO getProposal();
    }

    @Query("""
        select s as conversation, m as message, p as proposal from AssistantSessionPO s
        left join AssistantMessagePO m on m.sessionId = s.id
        left join AssistantProposalPO p on p.conversationId = s.id and p.turnId = m.id and p.status <> :excluded
        where s.id = :id and s.createdBy = :createdBy
        order by m.createdAt, p.createdAt
        """)
    List<ConversationRow> readOwned(String id, String createdBy, AssistantProposalPO.Status excluded);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from AssistantSessionPO s where s.id = :id and s.createdBy = :createdBy")
    Optional<AssistantSessionPO> lockOwned(String id, String createdBy);
    List<AssistantSessionPO> findByCreatedByOrderByUpdatedAtDesc(String createdBy);

    @Query("select s from AssistantSessionPO s where s.createdBy = :createdBy and s.mode = :mode"
        + " and (:keyword is null or locate(lower(cast(:keyword as String)), lower(s.title)) > 0)"
        + " and exists (select 1 from AssistantMessagePO m where m.sessionId = s.id)"
        + " order by s.updatedAt desc")
    List<AssistantSessionPO> findNonEmptyByCreatedByOrderByUpdatedAtDesc(@Param("createdBy") String createdBy,
                                                                        @Param("mode") AssistantMode mode,
                                                                        @Param("keyword") String keyword);

}
