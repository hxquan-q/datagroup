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
    void filtersEditGrantsBeforeCountingAndPagingAndIncludesOwners() {
        var owned = service("yield-owner", "alice");
        var userEdit = service("yield-user-edit", "bob");
        var groupEdit = service("yield-group-edit", "bob");
        grant(userEdit, PrincipalType.USER, "alice", Permission.EDIT);
        grant(groupEdit, PrincipalType.GROUP, "team", Permission.EDIT);
        grant(service("yield-view-only", "bob"), PrincipalType.USER, "alice", Permission.VIEW);
        grant(service("yield-other-team", "bob"), PrincipalType.GROUP, "other", Permission.EDIT);
        service("yield-private", "bob");
        service("unrelated", "alice");
        var page = services.findEditable("YIELD", McpServiceStatus.DRAFT, "alice", List.of("team"),
            PageRequest.of(0, 2, Sort.by("name")));

        assertThat(page.getTotalElements()).isEqualTo(3);
        assertThat(page.getContent()).extracting(McpServicePO::getId).containsExactly(groupEdit, owned);
        assertThat(services.findEditable("yield", null, "alice", List.of(), PageRequest.of(0, 10)).getContent())
            .extracting(McpServicePO::getId).containsExactlyInAnyOrder(owned, userEdit);
    }

    private String service(String code, String owner) {
        var service = new McpServicePO();
        service.setCode(code);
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
        acl.save(grant);
    }
}
