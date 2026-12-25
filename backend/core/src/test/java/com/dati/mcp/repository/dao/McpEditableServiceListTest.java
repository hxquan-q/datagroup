package com.dati.mcp.repository.dao;

import com.dati.mcp.domain.model.McpServiceStatus;
import com.dati.mcp.repository.po.McpServicePO;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.model.PrincipalType;
import com.dati.permission.domain.model.ResourceType;
import com.dati.permission.repository.dao.ResourceAclDAO;
import com.dati.permission.repository.po.ResourceAclPO;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
@ActiveProfiles("test")
class McpEditableServiceListTest {
    @Autowired
    private McpServiceDAO services;
    @Autowired
    private ResourceAclDAO acl;

    @Test
    void adminSearchIgnoresOwnershipAndEditGrants() {
        var owned = service("yield-owner", "alice");
        var userEdit = service("yield-user-edit", "bob");
        var groupEdit = service("yield-group-edit", "bob");
        grant(userEdit, PrincipalType.USER, "alice", Permission.EDIT);
        grant(groupEdit, PrincipalType.GROUP, "team", Permission.EDIT);
        var viewOnly = service("yield-view-only", "bob");
        grant(viewOnly, PrincipalType.USER, "alice", Permission.VIEW);
        var privateService = service("yield-private", "bob");
        service("unrelated", "alice");
        var page = services.searchByKeywordAndStatus("YIELD", McpServiceStatus.DRAFT,
            PageRequest.of(0, 2, Sort.by("name")));

        assertThat(page.getTotalElements()).isEqualTo(5);
        assertThat(page.getContent()).hasSize(2);
        assertThat(services.searchByKeywordAndStatus("yield", McpServiceStatus.DRAFT,
            PageRequest.of(0, 10)).getContent()).extracting(McpServicePO::getId)
            .containsExactlyInAnyOrder(owned, userEdit, groupEdit, viewOnly, privateService);
    }

    @Test
    void serviceListQueriesNoLongerFilterByAcl() {
        var first = service("first", "alice");
        var second = service("second", "bob");
        grant(second, PrincipalType.USER, "alice", Permission.EDIT);

        assertThat(services.findAllByNameContainingOrId("second", PageRequest.of(0, 10)).getContent())
            .extracting(McpServicePO::getId).containsExactly(second);
        assertThat(services.findAllByStatus(McpServiceStatus.DRAFT, PageRequest.of(0, 10)).getContent())
            .extracting(McpServicePO::getId).containsExactlyInAnyOrder(first, second);
    }

    private String service(String code, String owner) {
        var service = new McpServicePO();
        service.setCode(code + "-" + System.nanoTime());
        service.setName(code);
        service.setStatus(McpServiceStatus.DRAFT);
        service.setCreatedBy(owner);
        return services.save(service).getId();
    }

    private void grant(String id, PrincipalType type, String principal, Permission permission) {
        var grant = new ResourceAclPO();
        grant.setResourceType(ResourceType.MCP_SERVICE);
        grant.setResourceId(id);
        grant.setPrincipalType(type);
        grant.setPrincipalId(principal);
        grant.setPermission(permission);
        acl.saveAndFlush(grant);
    }
}
