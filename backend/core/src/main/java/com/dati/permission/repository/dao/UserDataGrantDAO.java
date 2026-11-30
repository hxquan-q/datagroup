package com.dati.permission.repository.dao;

import com.dati.permission.repository.po.UserDataGrantPO;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface UserDataGrantDAO extends JpaRepository<UserDataGrantPO, String> {

    List<UserDataGrantPO> findByUserIdAndGrantKey(String userId, String grantKey);

    List<UserDataGrantPO> findByUserIdAndGrantKeyAndDataSourceId(String userId, String grantKey, String dataSourceId);
}
