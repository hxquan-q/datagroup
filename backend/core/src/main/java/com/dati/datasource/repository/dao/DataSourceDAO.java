package com.dati.datasource.repository.dao;

import com.dati.datasource.repository.po.DataSourcePO;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;

public interface DataSourceDAO extends JpaRepository<DataSourcePO, String> {

    boolean existsByJdbcUrlAndUserName(String jdbcUrl, String userName);

    @Query("""
            SELECT d FROM DataSourcePO d
            WHERE locate(lower(:keyword), lower(d.name)) > 0
               OR d.id = :keyword
            """)
    Page<DataSourcePO> findAllByNameContainingOrId(@Param("keyword") String keyword, Pageable pageable);

    @Query("SELECT d.createdAt FROM DataSourcePO d")
    List<Instant> findAllCreatedAt();
}
