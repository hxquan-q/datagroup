package com.dati.semantic.repository.dao;

import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.semantic.repository.po.SubjectTablePO;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface SubjectTableDAO extends JpaRepository<SubjectTablePO, String> {
    List<SubjectTablePO> findBySubjectId(String subjectId);

    List<SubjectTablePO> findBySubjectIdIn(Collection<String> subjectIds);

    Optional<SubjectTablePO> findBySubjectIdAndTableId(String subjectId, String tableId);

    List<SubjectTablePO> findByTableId(String tableId);

    void deleteBySubjectIdAndTableId(String subjectId, String tableId);

    void deleteBySubjectId(String subjectId);

    @Modifying
    @Query("delete from SubjectTablePO st where st.tableId in :tableIds")
    void deleteByTableIdIn(@Param("tableIds") Collection<String> tableIds);

    boolean existsBySubjectIdAndTableId(String subjectId, String tableId);

    @Query("""
            SELECT ti FROM TableInfoPO ti
            WHERE ti.id IN (
                SELECT st.tableId FROM SubjectTablePO st WHERE st.subjectId = :subjectId
            )
            """)
    Page<TableInfoPO> findTablesBySubjectId(@Param("subjectId") String subjectId, Pageable pageable);

    interface CatalogEntry {
        String getSubjectId();
        String getTableId();
        String getDataSourceId();
        String getSchemaName();
        String getTableName();
        String getColumnName();
    }

    @Query("""
            SELECT st.subjectId AS subjectId, t.id AS tableId, t.dataSourceId AS dataSourceId,
                   t.schema AS schemaName, t.name AS tableName, c.name AS columnName
            FROM SubjectTablePO st
            JOIN TableInfoPO t ON t.id = st.tableId
            LEFT JOIN ColumnInfoPO c ON c.tableId = t.id
            WHERE st.subjectId IN :subjectIds
            """)
    List<CatalogEntry> findCurrentCatalog(@Param("subjectIds") Collection<String> subjectIds);

    @Query("""
            SELECT ti FROM TableInfoPO ti
            WHERE ti.id IN (
                SELECT st.tableId FROM SubjectTablePO st WHERE st.subjectId = :subjectId
            )
            AND (locate(lower(:keyword), lower(ti.name)) > 0
                 OR locate(lower(:keyword), lower(cast(ti.aliases as String))) > 0)
            """)
    Page<TableInfoPO> findTablesBySubjectIdAndNameContaining(
            @Param("subjectId") String subjectId,
            @Param("keyword") @Nullable String keyword,
            Pageable pageable);

    @Query("""
            SELECT st.subjectId, COUNT(st)
            FROM SubjectTablePO st
            WHERE st.subjectId IN :subjectIds
            GROUP BY st.subjectId
            """)
    List<Object[]> countBySubjectIdIn(@Param("subjectIds") Collection<String> subjectIds);
}
