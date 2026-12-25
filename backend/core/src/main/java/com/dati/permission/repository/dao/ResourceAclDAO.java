package com.dati.permission.repository.dao;

import com.dati.permission.domain.model.PrincipalType;
import com.dati.permission.domain.model.ResourceType;
import com.dati.permission.repository.po.ResourceAclPO;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ResourceAclDAO extends JpaRepository<ResourceAclPO, String> {

    Optional<ResourceAclPO> findByResourceTypeAndResourceIdAndPrincipalTypeAndPrincipalId(
            ResourceType resourceType, String resourceId, PrincipalType principalType, String principalId);

    /**
     * Sets the grant time of an existing grant to the database's current time. The entity field is
     * insert-only, so re-granting refreshes the stored time through this statement.
     */
    @Modifying
    @Query(value = "UPDATE resource_acl SET created_at = CURRENT_TIMESTAMP WHERE id = :id", nativeQuery = true)
    int refreshCreatedAt(@Param("id") String id);

    List<ResourceAclPO> findByResourceTypeAndResourceIdAndPrincipalTypeAndPrincipalIdIn(
            ResourceType resourceType, String resourceId, PrincipalType principalType, Collection<String> principalIds);

    List<ResourceAclPO> findByResourceTypeAndResourceId(ResourceType resourceType, String resourceId);

    List<ResourceAclPO> findByResourceTypeAndPrincipalTypeAndPrincipalIdOrderByCreatedAtDesc(
            ResourceType resourceType, PrincipalType principalType, String principalId);

    List<ResourceAclPO> findByResourceTypeAndPrincipalTypeAndPrincipalIdIn(
            ResourceType resourceType, PrincipalType principalType, Collection<String> principalIds);

    void deleteByResourceTypeAndResourceIdAndPrincipalTypeAndPrincipalId(
            ResourceType resourceType, String resourceId, PrincipalType principalType, String principalId);

    void deleteByResourceTypeAndResourceId(ResourceType resourceType, String resourceId);

    void deleteByPrincipalTypeAndPrincipalId(PrincipalType principalType, String principalId);
}
