package com.dati.auth.repository.dao;

import com.dati.auth.repository.po.UserGroupPO;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface UserGroupDAO extends JpaRepository<UserGroupPO, String> {

    boolean existsByNameIgnoreCase(String name);

    boolean existsByNameIgnoreCaseAndIdNot(String name, String id);

    List<UserGroupPO> findAllByOrderByNameAsc();

    List<UserGroupPO> findByNameContainingIgnoreCaseOrderByNameAsc(String keyword);
}
