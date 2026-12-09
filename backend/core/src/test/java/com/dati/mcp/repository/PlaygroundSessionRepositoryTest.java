package com.dati.mcp.repository;

import com.dati.mcp.repository.dao.PlaygroundSessionDAO;
import com.dati.mcp.repository.po.PlaygroundSessionPO;
import jakarta.persistence.EntityManager;
import org.hibernate.Session;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
@ActiveProfiles("test")
class PlaygroundSessionRepositoryTest {
    @Autowired private PlaygroundSessionDAO sessions;
    @Autowired private EntityManager entities;

    @Test
    void listsOnlyActiveSessionHeadersForTheUserAndService() {
        var first = save("owner", "service", "First", false);
        var second = save("owner", "service", "Second", false);
        save("owner", "other-service", "Other service", false);
        save("other-user", "service", "Other user", false);
        save("owner", "service", "Deleted", true);
        entities.createQuery("update PlaygroundSessionPO s set s.updatedAt = :earlier where s.id = :id")
            .setParameter("earlier", second.getUpdatedAt().minusSeconds(60))
            .setParameter("id", first.getId()).executeUpdate();
        entities.clear();

        var headers = sessions.findByUserIdAndServiceIdAndDeletedFalseOrderByUpdatedAtDesc("owner", "service");
        assertThat(headers).extracting(item -> item.getId()).containsExactly(second.getId(), first.getId());
        assertThat(headers.getFirst().getTitle()).isEqualTo("Second");
        assertThat(headers.getFirst().getUpdatedAt()).isEqualTo(second.getUpdatedAt());
        assertThat(entities.unwrap(Session.class).getStatistics().getEntityCount()).isZero();
        assertThat(sessions.findByIdAndUserIdAndDeletedFalse(first.getId(), "owner")).get()
            .extracting(PlaygroundSessionPO::getTranscript).isEqualTo(first.getTranscript());
    }

    private PlaygroundSessionPO save(String user, String service, String title, boolean deleted) {
        var session = new PlaygroundSessionPO();
        session.setUserId(user);
        session.setServiceId(service);
        session.setTitle(title);
        session.setDeleted(deleted);
        session.setTranscript(title.repeat(1000));
        return sessions.saveAndFlush(session);
    }
}
