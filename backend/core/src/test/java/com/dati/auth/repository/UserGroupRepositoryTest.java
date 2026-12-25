package com.dati.auth.repository;

import com.dati.auth.repository.dao.UserGroupDAO;
import com.dati.auth.repository.dao.UserGroupMemberDAO;
import com.dati.auth.repository.po.UserGroupMemberPO;
import com.dati.auth.repository.po.UserGroupPO;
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
@DisplayName("User group repository tests")
class UserGroupRepositoryTest {

    @Autowired
    private UserGroupDAO groupDAO;

    @Autowired
    private UserGroupMemberDAO memberDAO;

    private UserGroupPO group(String name) {
        UserGroupPO po = new UserGroupPO();
        po.setName(name);
        return po;
    }

    private UserGroupMemberPO member(String groupId, String userId) {
        UserGroupMemberPO po = new UserGroupMemberPO();
        po.setGroupId(groupId);
        po.setUserId(userId);
        return po;
    }

    @Test
    void savesAndChecksExistingGroupNamesCaseInsensitively() {
        UserGroupPO saved = groupDAO.save(group("Quality"));

        assertThat(groupDAO.findById(saved.getId())).isPresent();
        assertThat(groupDAO.existsByNameIgnoreCase("Quality")).isTrue();
        assertThat(groupDAO.existsByNameIgnoreCase("quality")).isTrue();
        assertThat(groupDAO.existsByNameIgnoreCase("生产部")).isFalse();
    }

    @Test
    void rejectsDuplicateGroupName() {
        groupDAO.saveAndFlush(group("质量部"));

        assertThrows(DataIntegrityViolationException.class, () -> groupDAO.saveAndFlush(group("质量部")));
    }

    @Test
    void listsGroupsByNameAndFiltersCaseInsensitively() {
        groupDAO.save(group("Quality"));
        groupDAO.save(group("quality-lab"));
        groupDAO.save(group("生产部"));

        assertThat(groupDAO.findByNameContainingIgnoreCaseOrderByNameAsc("QUALITY"))
                .extracting(UserGroupPO::getName)
                .containsExactly("Quality", "quality-lab");
        assertThat(groupDAO.findAllByOrderByNameAsc()).hasSize(3);
    }

    @Test
    void savesMembersAndFindsThemFromEitherSide() {
        UserGroupPO saved = groupDAO.save(group("质量部"));
        memberDAO.save(member(saved.getId(), "user-1"));
        memberDAO.save(member(saved.getId(), "user-2"));

        assertThat(memberDAO.findByUserId("user-1")).extracting(UserGroupMemberPO::getGroupId)
                .containsExactly(saved.getId());
        assertThat(memberDAO.findByGroupId(saved.getId())).extracting(UserGroupMemberPO::getUserId)
                .containsExactlyInAnyOrder("user-1", "user-2");
        assertThat(memberDAO.findByGroupIdAndUserId(saved.getId(), "user-1")).isPresent();
        assertThat(memberDAO.findByGroupIdAndUserId(saved.getId(), "user-3")).isEmpty();
    }

    @Test
    void rejectsDuplicateMembership() {
        UserGroupPO saved = groupDAO.save(group("质量部"));
        memberDAO.saveAndFlush(member(saved.getId(), "user-1"));

        assertThrows(DataIntegrityViolationException.class,
                () -> memberDAO.saveAndFlush(member(saved.getId(), "user-1")));
    }

    @Test
    void countsMembersPerGroup() {
        UserGroupPO first = groupDAO.save(group("质量部"));
        UserGroupPO second = groupDAO.save(group("生产部"));
        memberDAO.save(member(first.getId(), "user-1"));
        memberDAO.save(member(first.getId(), "user-2"));
        memberDAO.save(member(second.getId(), "user-1"));

        List<Object[]> rows = memberDAO.countByGroupIdIn(List.of(first.getId(), second.getId()));

        assertThat(rows).hasSize(2);
        java.util.Map<String, Long> counts = rows.stream()
                .collect(java.util.stream.Collectors.toMap(
                        row -> (String) row[0], row -> ((Number) row[1]).longValue()));
        assertThat(counts)
                .containsEntry(first.getId(), 2L)
                .containsEntry(second.getId(), 1L);
    }

    @Test
    void deletesEveryMemberOfOneGroup() {
        UserGroupPO first = groupDAO.save(group("质量部"));
        UserGroupPO second = groupDAO.save(group("生产部"));
        memberDAO.save(member(first.getId(), "user-1"));
        memberDAO.save(member(first.getId(), "user-2"));
        memberDAO.save(member(second.getId(), "user-3"));

        memberDAO.deleteByGroupId(first.getId());

        assertThat(memberDAO.findByGroupId(first.getId())).isEmpty();
        assertThat(memberDAO.findByGroupId(second.getId())).hasSize(1);
    }
}
