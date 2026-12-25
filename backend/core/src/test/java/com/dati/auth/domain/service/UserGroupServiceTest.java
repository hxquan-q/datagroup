package com.dati.auth.domain.service;

import com.dati.auth.repository.dao.UserGroupMemberDAO;
import com.dati.auth.repository.po.UserGroupMemberPO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("UserGroupService unit tests")
class UserGroupServiceTest {

    @Mock
    private UserGroupMemberDAO memberDAO;

    @Test
    void everyUserImplicitlyBelongsToAllUsersGroup() {
        when(memberDAO.findByUserId("any-user-id")).thenReturn(List.of());

        assertThat(service().groupIdsOf("any-user-id"))
                .containsExactly(UserGroupService.ALL_USERS);
    }

    @Test
    void returnsAllUsersAndEveryStoredMembership() {
        when(memberDAO.findByUserId("user-1"))
                .thenReturn(List.of(member("group-1"), member("group-2")));

        assertThat(service().groupIdsOf("user-1"))
                .containsExactlyInAnyOrder(UserGroupService.ALL_USERS, "group-1", "group-2");
    }

    @Test
    void readsMembershipFromDatabaseOnEveryCall() {
        when(memberDAO.findByUserId("user-1"))
                .thenReturn(List.of(member("group-1")), List.of());
        UserGroupService service = service();

        assertThat(service.groupIdsOf("user-1")).contains("group-1");
        assertThat(service.groupIdsOf("user-1")).containsExactly(UserGroupService.ALL_USERS);
        verify(memberDAO, times(2)).findByUserId("user-1");
    }

    private UserGroupService service() {
        return new UserGroupService(memberDAO);
    }

    private static UserGroupMemberPO member(String groupId) {
        UserGroupMemberPO po = new UserGroupMemberPO();
        po.setGroupId(groupId);
        po.setUserId("user-1");
        return po;
    }
}
