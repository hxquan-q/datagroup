package com.dati.datasource.repository.dao;

import com.dati.datasource.repository.po.ColumnValuePO;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface ColumnValueDAO extends JpaRepository<ColumnValuePO, String> {

    List<ColumnValuePO> findByColumnId(String columnId);

    List<ColumnValuePO> findByDataSourceId(String dataSourceId);

    void deleteByColumnId(String columnId);

    @Query("SELECT v FROM ColumnValuePO v WHERE v.columnId = :columnId "
        + "AND (:keyword IS NULL OR v.value LIKE concat('%', :keyword, '%') ESCAPE '!')")
    Page<ColumnValuePO> searchByColumnId(@Param("columnId") String columnId,
                                         @Param("keyword") String keyword, Pageable pageable);
}
