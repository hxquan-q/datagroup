package com.dati.datasource.repository.dao;

import com.dati.datasource.repository.po.MetadataSyncLogPO;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface MetadataSyncLogDAO extends JpaRepository<MetadataSyncLogPO, String> {
    Page<MetadataSyncLogPO> findByDatasourceIdOrderByCreatedAtDesc(String datasourceId, Pageable pageable);
}
