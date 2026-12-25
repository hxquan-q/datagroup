package com.dati.datasource.repository.dao;

import com.dati.datasource.repository.po.DataSourcePO;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.model.PrincipalType;
import com.dati.permission.domain.model.ResourceType;
import com.dati.permission.repository.dao.ResourceAclDAO;
import com.dati.permission.repository.po.ResourceAclPO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
@ActiveProfiles("test")
@DisplayName("DataSource admin query tests")
class DataSourceAccessibleTest {

    @Autowired
    private DataSourceDAO dataSourceDAO;

    @Autowired
    private ResourceAclDAO aclDAO;

    /** 不手动设 id（Hibernate 6 对手动 id + save 走 merge，无行时报 StaleObjectState），由数据库生成 UUID。 */
    private DataSourcePO ds(String createdBy, String name) {
        DataSourcePO po = new DataSourcePO();
        po.setCreatedBy(createdBy);
        po.setName(name);
        return po;
    }

    private void acl(String resourceId, Permission permission) {
        ResourceAclPO po = new ResourceAclPO();
        po.setResourceType(ResourceType.DATA_SOURCE);
        po.setResourceId(resourceId);
        po.setPrincipalType(PrincipalType.USER);
        po.setPrincipalId("u1");
        po.setPermission(permission);
        aclDAO.save(po);
    }

    @Test
    void findAllByNameContainingOrId_matchesNameCaseInsensitively() {
        String sales = dataSourceDAO.save(ds("u1", "Sales")).getId();
        dataSourceDAO.save(ds("u2", "other"));

        Page<DataSourcePO> page = dataSourceDAO.findAllByNameContainingOrId(
                "sales", PageRequest.of(0, 10));
        assertThat(page.getContent()).extracting(DataSourcePO::getId).containsExactly(sales);
    }

    @Test
    void findAllByNameContainingOrId_matchesExactId() {
        String first = dataSourceDAO.save(ds("u1", "alpha")).getId();
        dataSourceDAO.save(ds("u1", "beta"));

        Page<DataSourcePO> page = dataSourceDAO.findAllByNameContainingOrId(
                first, PageRequest.of(0, 10));
        assertThat(page.getContent()).extracting(DataSourcePO::getId).containsExactly(first);
    }

    @Test
    void findAllByNameContainingOrId_treatsWildcardsLiterally() {
        String underscore = dataSourceDAO.save(ds("u1", "sales_data")).getId();
        dataSourceDAO.save(ds("u1", "salesdata"));

        Page<DataSourcePO> percent = dataSourceDAO.findAllByNameContainingOrId(
                "%", PageRequest.of(0, 10));
        Page<DataSourcePO> underscorePage = dataSourceDAO.findAllByNameContainingOrId(
                "_", PageRequest.of(0, 10));

        assertThat(percent.getContent()).isEmpty();
        assertThat(underscorePage.getContent()).extracting(DataSourcePO::getId)
                .containsExactly(underscore);
    }

    @Test
    void findAllCreatedAt_returnsAllRows() {
        dataSourceDAO.save(ds("u2", "public-ds"));
        dataSourceDAO.save(ds("u3", "another"));

        assertThat(dataSourceDAO.findAllCreatedAt()).hasSize(2);
    }

    @Test
    void findAllByNameContainingOrId_ignoresAclRows() {
        String granted = dataSourceDAO.save(ds("u3", "team-ds")).getId();
        dataSourceDAO.save(ds("u4", "other-ds"));
        acl(granted, Permission.VIEW);

        Page<DataSourcePO> page = dataSourceDAO.findAllByNameContainingOrId(
                "ds", PageRequest.of(0, 10));
        assertThat(page.getContent()).hasSize(2);
    }
}
