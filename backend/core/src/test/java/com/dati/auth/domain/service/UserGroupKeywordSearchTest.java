package com.dati.auth.domain.service;

import com.dati.auth.repository.dao.UserGroupDAO;
import com.dati.auth.repository.dao.UserGroupMemberDAO;
import com.dati.auth.repository.dao.UserRepository;
import com.dati.auth.repository.po.UserGroupPO;
import com.dati.auth.server.pojo.UserGroupVO;
import com.dati.permission.domain.service.AdminAuditService;
import com.dati.permission.domain.service.PermissionService;
import com.dati.permission.repository.dao.ResourceAclDAO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

@DataJpaTest
@ActiveProfiles("test")
@DisplayName("User group keyword search tests")
class UserGroupKeywordSearchTest {

    @Autowired
    private UserGroupDAO groupDAO;

    @Autowired
    private UserGroupMemberDAO memberDAO;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private ResourceAclDAO aclDAO;

    @Test
    @DisplayName("listGroups treats LIKE wildcards in the keyword literally")
    void listGroupsTreatsLikeWildcardsLiterally() {
        groupDAO.save(group("100% 质量"));
        groupDAO.save(group("1000 质量"));
        groupDAO.save(group("a_b 产线"));
        groupDAO.save(group("axb 产线"));
        groupDAO.save(group("wow! 组"));
        groupDAO.save(group("wow 组"));
        UserGroupAdminService service = new UserGroupAdminService(mock(PermissionService.class),
            mock(AdminAuditService.class), groupDAO, memberDAO, userRepository, aclDAO);

        assertThat(names(service, "%")).containsExactly("100% 质量");
        assertThat(names(service, "_")).containsExactly("a_b 产线");
        assertThat(names(service, "!")).containsExactly("wow! 组");
    }

    private static List<String> names(UserGroupAdminService service, String keyword) {
        return service.listGroups(keyword).stream()
            .filter(group -> !group.isBuiltIn())
            .map(UserGroupVO::getName)
            .toList();
    }

    private static UserGroupPO group(String name) {
        UserGroupPO po = new UserGroupPO();
        po.setName(name);
        return po;
    }
}
