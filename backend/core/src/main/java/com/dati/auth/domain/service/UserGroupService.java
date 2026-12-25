package com.dati.auth.domain.service;

import com.dati.auth.repository.dao.UserGroupMemberDAO;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;
import java.util.Set;

/** Resolves the groups a user belongs to for permission checks; membership is read from the database on every call. */
@Service
public class UserGroupService {

    /** Built-in group every authenticated user belongs to; it is not stored in {@code user_group}. */
    public static final String ALL_USERS = "ALL_USERS";

    private final UserGroupMemberDAO memberDAO;

    public UserGroupService(UserGroupMemberDAO memberDAO) {
        this.memberDAO = memberDAO;
    }

    /** Returns the built-in all-users group plus every stored group the user is a member of. */
    @Transactional(readOnly = true)
    public Set<String> groupIdsOf(String userId) {
        Set<String> groupIds = new HashSet<>();
        groupIds.add(ALL_USERS);
        memberDAO.findByUserId(userId).forEach(member -> groupIds.add(member.getGroupId()));
        return groupIds;
    }
}
