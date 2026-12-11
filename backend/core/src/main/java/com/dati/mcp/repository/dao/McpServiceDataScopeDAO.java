package com.dati.mcp.repository.dao;

import com.dati.mcp.repository.po.McpServiceDataScopePO;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;

@Repository
public interface McpServiceDataScopeDAO extends JpaRepository<McpServiceDataScopePO, String> {

    List<McpServiceDataScopePO> findAllByServiceId(String serviceId);

    List<McpServiceDataScopePO> findAllByServiceIdIn(Collection<String> serviceIds);

    List<McpServiceDataScopePO> findAllByReferenceIdIn(Collection<String> referenceIds);

    void deleteAllByServiceId(String serviceId);

}
