package com.dati.semantic.repository.dao;

import com.dati.semantic.repository.po.AssistantProviderPO;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface AssistantProviderDAO extends JpaRepository<AssistantProviderPO, String> {
    List<AssistantProviderPO> findByDeletedFalseOrderByCreatedAtAsc();
}
