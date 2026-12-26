package com.dati.auth.repository.dao;

import com.dati.auth.repository.po.UserGroupPO;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface UserGroupDAO extends JpaRepository<UserGroupPO, String> {

    boolean existsByNameIgnoreCase(String name);

    boolean existsByNameIgnoreCaseAndIdNot(String name, String id);

    List<UserGroupPO> findAllByOrderByNameAsc();

    /** Groups whose name contains the keyword case-insensitively; the caller escapes LIKE wildcards with {@code !}. */
    @Query("""
        SELECT g FROM UserGroupPO g
        WHERE upper(g.name) LIKE upper(concat('%', :keyword, '%')) ESCAPE '!'
        ORDER BY g.name
        """)
    List<UserGroupPO> findByNameContainingIgnoreCaseOrderByNameAsc(@Param("keyword") String keyword);
}
