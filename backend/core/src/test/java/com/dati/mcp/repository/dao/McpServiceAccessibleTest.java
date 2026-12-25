package com.dati.mcp.repository.dao;

import com.dati.mcp.domain.model.McpServiceStatus;
import com.dati.mcp.repository.po.McpServicePO;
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
@DisplayName("McpService list query tests")
class McpServiceAccessibleTest {

    @Autowired
    private McpServiceDAO mcpServiceDAO;

    @Autowired
    private ResourceAclDAO aclDAO;

    /** 不手动设 id（Hibernate 6 对手动 id + save 走 merge，无行时报 StaleObjectState），由数据库生成 UUID。 */
    private McpServicePO svc(String createdBy, String name, McpServiceStatus status) {
        McpServicePO po = new McpServicePO();
        po.setCreatedBy(createdBy);
        po.setName(name);
        po.setCode("code-" + System.nanoTime());
        po.setStatus(status);
        return po;
    }

    private void acl(String resourceId, Permission permission) {
        ResourceAclPO po = new ResourceAclPO();
        po.setResourceType(ResourceType.MCP_SERVICE);
        po.setResourceId(resourceId);
        po.setPrincipalType(PrincipalType.USER);
        po.setPrincipalId("u1");
        po.setPermission(permission);
        aclDAO.save(po);
    }

    @Test
    void findAllByStatus_returnsOnlyMatchingStatus() {
        String published = mcpServiceDAO.save(svc("u1", "mine", McpServiceStatus.PUBLISHED)).getId();
        mcpServiceDAO.save(svc("u2", "theirs", McpServiceStatus.DRAFT));

        Page<McpServicePO> page = mcpServiceDAO.findAllByStatus(
                McpServiceStatus.PUBLISHED, PageRequest.of(0, 10));
        assertThat(page.getContent()).extracting(McpServicePO::getId).containsExactly(published);
    }

    @Test
    void searchByKeywordAndStatus_filtersByKeywordAndStatus() {
        String published = mcpServiceDAO.save(svc("u2", "sales", McpServiceStatus.PUBLISHED)).getId();
        mcpServiceDAO.save(svc("u3", "sales", McpServiceStatus.DRAFT));
        mcpServiceDAO.save(svc("u3", "other", McpServiceStatus.PUBLISHED));

        Page<McpServicePO> page = mcpServiceDAO.searchByKeywordAndStatus(
                "sales", McpServiceStatus.PUBLISHED, PageRequest.of(0, 10));
        assertThat(page.getContent()).extracting(McpServicePO::getId).containsExactly(published);
    }

    @Test
    void findAllByStatus_includesServicesRegardlessOfCreatorOrAcl() {
        String granted = mcpServiceDAO.save(svc("u3", "another", McpServiceStatus.PUBLISHED)).getId();
        mcpServiceDAO.save(svc("u2", "public-svc", McpServiceStatus.PUBLISHED));
        acl(granted, Permission.EDIT);

        Page<McpServicePO> page = mcpServiceDAO.findAllByStatus(
                McpServiceStatus.PUBLISHED, PageRequest.of(0, 10));
        assertThat(page.getContent()).hasSize(2);
    }

    @Test
    void keywordSearchTreatsWildcardsLiterally() {
        String underscore = mcpServiceDAO.save(svc("u1", "sales_data", McpServiceStatus.DRAFT)).getId();
        mcpServiceDAO.save(svc("u1", "salesdata", McpServiceStatus.DRAFT));

        Page<McpServicePO> percent = mcpServiceDAO.searchByKeywordAndStatus(
                "%", McpServiceStatus.DRAFT, PageRequest.of(0, 10));
        Page<McpServicePO> underscorePage = mcpServiceDAO.searchByKeywordAndStatus(
                "_", McpServiceStatus.DRAFT, PageRequest.of(0, 10));

        assertThat(percent.getContent()).isEmpty();
        assertThat(underscorePage.getContent()).extracting(McpServicePO::getId)
                .containsExactly(underscore);
    }

    @Test
    void findAllCreatedAt_returnsAllRows() {
        mcpServiceDAO.save(svc("u3", "team-svc", McpServiceStatus.DRAFT));
        mcpServiceDAO.save(svc("u2", "other-svc", McpServiceStatus.PUBLISHED));

        assertThat(mcpServiceDAO.findAllCreatedAt()).hasSize(2);
    }
}
