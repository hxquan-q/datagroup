package com.dati.semantic.repository.dao;

import com.dati.semantic.domain.model.AssistantMode;
import com.dati.semantic.repository.po.AssistantSessionPO;
import com.dati.semantic.repository.po.AssistantMessagePO;
import com.dati.semantic.repository.po.AssistantProposalPO;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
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

    @Query("""
        select s from AssistantSessionPO s where s.createdBy = :createdBy and s.mode = :mode
        and exists (select 1 from AssistantMessagePO m where m.sessionId = s.id and m.role = 'user')
        order by s.updatedAt desc, s.id
        """)
    List<AssistantSessionPO> listOwned(String createdBy, AssistantMode mode);

    interface SearchRow {
        AssistantSessionPO getConversation();
        String getTurnId();
        String getExcerpt();
    }

    /** Returns matching prompts newest first, and a title-only row if no prompt matches. */
    @Query("""
        select s as conversation, m.id as turnId,
            substring(m.content, greatest(1, locate(lower(:keyword), lower(m.content)) - 8), 72) as excerpt
        from AssistantSessionPO s
        left join AssistantMessagePO m on m.sessionId = s.id and m.role = 'user'
            and locate(lower(:keyword), lower(m.content)) > 0
        where s.createdBy = :createdBy and s.mode = :mode and (
            m.id is not null or (locate(lower(:keyword), lower(s.title)) > 0
                and exists (select 1 from AssistantMessagePO p where p.sessionId = s.id and p.role = 'user')))
        order by s.updatedAt desc, s.id, m.createdAt desc, m.id desc
        """)
    List<SearchRow> searchOwned(String createdBy, AssistantMode mode, String keyword);
}
