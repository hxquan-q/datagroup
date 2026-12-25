package com.dati.permission.repository;

import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.model.PrincipalType;
import com.dati.permission.domain.model.ResourceType;
import com.dati.permission.repository.dao.ResourceAclDAO;
import com.dati.permission.repository.po.ResourceAclPO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

@DataJpaTest
@ActiveProfiles("test")
@DisplayName("ResourceAcl repository tests")
class ResourceAclRepositoryTest {

    @Autowired
    private ResourceAclDAO aclDAO;

    private ResourceAclPO acl(String principalId, Permission permission) {
        return acl(ResourceType.DATA_SOURCE, "ds-1", PrincipalType.USER, principalId, permission);
    }

    private ResourceAclPO acl(ResourceType resourceType, String resourceId, PrincipalType principalType,
                              String principalId, Permission permission) {
        ResourceAclPO po = new ResourceAclPO();
        po.setResourceType(resourceType);
        po.setResourceId(resourceId);
        po.setPrincipalType(principalType);
        po.setPrincipalId(principalId);
        po.setPermission(permission);
        return po;
    }

    @Test
    void saveAndFindByResourceAndPrincipal() {
        aclDAO.save(acl("user-b", Permission.EDIT));
        var found = aclDAO.findByResourceTypeAndResourceIdAndPrincipalTypeAndPrincipalId(
                ResourceType.DATA_SOURCE, "ds-1", PrincipalType.USER, "user-b");
        assertThat(found).isPresent();
        assertThat(found.get().getPermission()).isEqualTo(Permission.EDIT);
    }

    @Test
    void sameResourceAndPrincipalIsUnique() {
        aclDAO.save(acl("user-b", Permission.VIEW));
        assertThrows(DataIntegrityViolationException.class,
                () -> aclDAO.saveAndFlush(acl("user-b", Permission.EDIT)));
    }

    @Test
    void findListByResource() {
        aclDAO.save(acl("user-b", Permission.VIEW));
        aclDAO.save(acl("user-c", Permission.EDIT));
        List<ResourceAclPO> list = aclDAO.findByResourceTypeAndResourceId(ResourceType.DATA_SOURCE, "ds-1");
        assertThat(list).hasSize(2);
    }

    @Test
    void deleteByResourceAndPrincipal() {
        aclDAO.save(acl("user-b", Permission.VIEW));
        aclDAO.deleteByResourceTypeAndResourceIdAndPrincipalTypeAndPrincipalId(
                ResourceType.DATA_SOURCE, "ds-1", PrincipalType.USER, "user-b");
        assertThat(aclDAO.findByResourceTypeAndResourceIdAndPrincipalTypeAndPrincipalId(
                ResourceType.DATA_SOURCE, "ds-1", PrincipalType.USER, "user-b")).isEmpty();
    }

    @Test
    void deleteAllByResource() {
        aclDAO.save(acl("user-b", Permission.VIEW));
        aclDAO.save(acl("user-c", Permission.VIEW));
        aclDAO.deleteByResourceTypeAndResourceId(ResourceType.DATA_SOURCE, "ds-1");
        assertThat(aclDAO.findByResourceTypeAndResourceId(ResourceType.DATA_SOURCE, "ds-1")).isEmpty();
    }

    @Test
    void findGrantsByPrincipal() {
        aclDAO.save(acl(ResourceType.SUBJECT, "sub-1", PrincipalType.USER, "user-b", Permission.VIEW));
        aclDAO.save(acl(ResourceType.SUBJECT, "sub-2", PrincipalType.USER, "user-b", Permission.VIEW));
        aclDAO.save(acl(ResourceType.SUBJECT, "sub-1", PrincipalType.USER, "user-c", Permission.VIEW));

        List<ResourceAclPO> grants = aclDAO.findByResourceTypeAndPrincipalTypeAndPrincipalIdOrderByCreatedAtDesc(
                ResourceType.SUBJECT, PrincipalType.USER, "user-b");

        assertThat(grants).extracting(ResourceAclPO::getResourceId)
                .containsExactlyInAnyOrder("sub-1", "sub-2");
    }

    @Test
    void findGrantsByPrincipalsIn() {
        aclDAO.save(acl(ResourceType.SUBJECT, "sub-1", PrincipalType.GROUP, "group-1", Permission.VIEW));
        aclDAO.save(acl(ResourceType.SUBJECT, "sub-2", PrincipalType.GROUP, "group-2", Permission.VIEW));
        aclDAO.save(acl(ResourceType.SUBJECT, "sub-1", PrincipalType.GROUP, "ALL_USERS", Permission.VIEW));
        aclDAO.save(acl(ResourceType.SUBJECT, "sub-1", PrincipalType.USER, "group-1", Permission.VIEW));

        List<ResourceAclPO> grants = aclDAO.findByResourceTypeAndPrincipalTypeAndPrincipalIdIn(
                ResourceType.SUBJECT, PrincipalType.GROUP, List.of("group-1", "group-2"));

        assertThat(grants).extracting(ResourceAclPO::getPrincipalId)
                .containsExactlyInAnyOrder("group-1", "group-2");
    }

    @Test
    void deleteAllRowsByPrincipal() {
        aclDAO.save(acl(ResourceType.SUBJECT, "sub-1", PrincipalType.GROUP, "group-1", Permission.VIEW));
        aclDAO.save(acl(ResourceType.SUBJECT, "sub-2", PrincipalType.GROUP, "group-1", Permission.VIEW));
        aclDAO.save(acl(ResourceType.SUBJECT, "sub-1", PrincipalType.GROUP, "group-2", Permission.VIEW));
        aclDAO.save(acl(ResourceType.SUBJECT, "sub-1", PrincipalType.USER, "group-1", Permission.VIEW));

        aclDAO.deleteByPrincipalTypeAndPrincipalId(PrincipalType.GROUP, "group-1");

        assertThat(aclDAO.findByResourceTypeAndPrincipalTypeAndPrincipalIdIn(
                ResourceType.SUBJECT, PrincipalType.GROUP, List.of("group-1", "group-2")))
                .extracting(ResourceAclPO::getPrincipalId)
                .containsExactly("group-2");
        assertThat(aclDAO.findByResourceTypeAndPrincipalTypeAndPrincipalIdIn(
                ResourceType.SUBJECT, PrincipalType.USER, List.of("group-1")))
                .hasSize(1);
    }
}
