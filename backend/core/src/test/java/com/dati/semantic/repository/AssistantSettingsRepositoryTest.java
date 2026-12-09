package com.dati.semantic.repository;

import com.dati.semantic.repository.dao.AssistantSettingsDAO;
import com.dati.semantic.repository.po.AssistantSettingsPO;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
@ActiveProfiles("test")
class AssistantSettingsRepositoryTest {

    @Autowired
    private AssistantSettingsDAO settingsDAO;

    @Autowired
    private EntityManager entityManager;

    @Test
    void firstSaveKeepsTheFixedRowIdSoSettingsCanBeReadBack() {
        AssistantSettingsPO po = new AssistantSettingsPO();
        po.setId("default");
        po.setTimeoutSeconds(2);
        settingsDAO.save(po);
        entityManager.flush();
        entityManager.clear();

        assertThat(settingsDAO.findAll()).extracting(AssistantSettingsPO::getId).containsExactly("default");
        assertThat(settingsDAO.findById("default")).get().extracting(AssistantSettingsPO::getTimeoutSeconds).isEqualTo(2);
    }
}
