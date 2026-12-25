package com.dati.auth.repository.dao;

import com.dati.auth.repository.po.UserGroupMemberPO;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface UserGroupMemberDAO extends JpaRepository<UserGroupMemberPO, String> {

    List<UserGroupMemberPO> findByUserId(String userId);

    List<UserGroupMemberPO> findByUserIdIn(Collection<String> userIds);

    List<UserGroupMemberPO> findByGroupId(String groupId);

    Optional<UserGroupMemberPO> findByGroupIdAndUserId(String groupId, String userId);

    void deleteByGroupId(String groupId);

    @Query("""
            SELECT m.groupId AS groupId, COUNT(m) AS total
            FROM UserGroupMemberPO m
            WHERE m.groupId IN :groupIds
            GROUP BY m.groupId
            """)
    List<Object[]> countByGroupIdIn(@Param("groupIds") Collection<String> groupIds);
}
