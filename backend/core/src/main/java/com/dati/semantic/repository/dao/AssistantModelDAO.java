package com.dati.semantic.repository.dao;

import com.dati.semantic.repository.po.AssistantModelPO;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface AssistantModelDAO extends JpaRepository<AssistantModelPO, String> {
    List<AssistantModelPO> findByProviderIdAndDeletedFalse(String providerId);

    List<AssistantModelPO> findByDeletedFalse();

    Optional<AssistantModelPO> findFirstByIsDefaultTrueAndDeletedFalseOrderByCreatedAtAsc();
}
