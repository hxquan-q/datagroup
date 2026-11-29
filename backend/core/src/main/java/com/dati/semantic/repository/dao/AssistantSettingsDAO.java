package com.dati.semantic.repository.dao;

import com.dati.semantic.repository.po.AssistantSettingsPO;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface AssistantSettingsDAO extends JpaRepository<AssistantSettingsPO, String> {
}
