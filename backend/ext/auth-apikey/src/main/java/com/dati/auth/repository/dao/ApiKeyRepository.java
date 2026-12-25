package com.dati.auth.repository.dao;

import com.dati.auth.repository.po.ApiKeyPO;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface ApiKeyRepository extends JpaRepository<ApiKeyPO, String> {

    Optional<ApiKeyPO> findByKeyHash(String keyHash);

    List<ApiKeyPO> findByUserIdOrderByCreatedAtDesc(String userId);

    /** Deletes every API key of one user; runs in the caller's transaction. */
    @Modifying
    @Query("DELETE FROM ApiKeyPO k WHERE k.userId = :userId")
    int deleteByUserId(@Param("userId") String userId);

}
