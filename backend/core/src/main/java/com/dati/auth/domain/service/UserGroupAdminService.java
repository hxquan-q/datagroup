package com.dati.auth.domain.service;

import com.dati.auth.repository.dao.UserGroupDAO;
import com.dati.auth.repository.dao.UserGroupMemberDAO;
import com.dati.auth.repository.dao.UserRepository;
import com.dati.auth.repository.po.UserGroupMemberPO;
import com.dati.auth.repository.po.UserGroupPO;
import com.dati.auth.repository.po.UserPO;
import com.dati.auth.server.pojo.UserBriefVO;
import com.dati.auth.server.pojo.UserGroupVO;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.LikePattern;
import com.dati.permission.domain.model.AuditAction;
import com.dati.permission.domain.model.AuditTargetType;
import com.dati.permission.domain.model.PrincipalType;
import com.dati.permission.domain.service.AdminAuditService;
import com.dati.permission.domain.service.PermissionService;
import com.dati.permission.repository.dao.ResourceAclDAO;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Administrator operations on user groups and their members; audit entries join the caller's transaction. */
@Service
public class UserGroupAdminService {

    private static final int NAME_MAX_LENGTH = 64;
    private static final int DESCRIPTION_MAX_LENGTH = 256;

    private final PermissionService permissionService;
    private final AdminAuditService adminAuditService;
    private final UserGroupDAO userGroupDAO;
    private final UserGroupMemberDAO memberDAO;
    private final UserRepository userRepository;
    private final ResourceAclDAO aclDAO;

    public UserGroupAdminService(PermissionService permissionService,
                                 AdminAuditService adminAuditService,
                                 UserGroupDAO userGroupDAO,
                                 UserGroupMemberDAO memberDAO,
                                 UserRepository userRepository,
                                 ResourceAclDAO aclDAO) {
        this.permissionService = permissionService;
        this.adminAuditService = adminAuditService;
        this.userGroupDAO = userGroupDAO;
        this.memberDAO = memberDAO;
        this.userRepository = userRepository;
        this.aclDAO = aclDAO;
    }

    /** Lists the built-in all-users group first, then stored groups ordered by name. */
    @Transactional(readOnly = true)
    public List<UserGroupVO> listGroups(String keyword) {
        permissionService.requireAdmin();
        List<UserGroupPO> groups = keyword == null || keyword.isBlank()
                ? userGroupDAO.findAllByOrderByNameAsc()
                : userGroupDAO.findByNameContainingIgnoreCaseOrderByNameAsc(LikePattern.escape(keyword.trim()));
        Map<String, Long> memberCounts = memberCounts(groups.stream().map(UserGroupPO::getId).toList());
        List<UserGroupVO> result = new ArrayList<>();
        result.add(builtInGroup());
        for (UserGroupPO group : groups) {
            UserGroupVO vo = new UserGroupVO();
            vo.setId(group.getId());
            vo.setName(group.getName());
            vo.setDescription(group.getDescription());
            vo.setMemberCount(memberCounts.getOrDefault(group.getId(), 0L).intValue());
            result.add(vo);
        }
        return result;
    }

    @Transactional
    public String createGroup(String rawName, String description) {
        permissionService.requireAdmin();
        String name = validateName(rawName);
        validateDescription(description);
        if (userGroupDAO.existsByNameIgnoreCase(name)) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, "user group name already exists: " + name);
        }
        String actor = RequestContext.currentUserId();
        UserGroupPO po = new UserGroupPO();
        po.setName(name);
        po.setDescription(description);
        po.setCreatedBy(actor);
        po.setUpdatedBy(actor);
        UserGroupPO saved = userGroupDAO.save(po);
        adminAuditService.record(AuditTargetType.USER_GROUP, saved.getId(), saved.getName(),
                AuditAction.CREATE, null, snapshot(saved));
        return saved.getId();
    }

    /** Partial update: a null name or description keeps the stored value. */
    @Transactional
    public void updateGroup(String id, String rawName, String description) {
        permissionService.requireAdmin();
        rejectBuiltIn(id, "built-in group cannot be modified");
        UserGroupPO po = requireGroup(id);
        Map<String, Object> oldValue = snapshot(po);
        if (rawName != null) {
            String name = validateName(rawName);
            if (!name.equals(po.getName())) {
                if (userGroupDAO.existsByNameIgnoreCaseAndIdNot(name, po.getId())) {
                    throw new DatiException(ErrorCode.INVALID_PARAMETER, "user group name already exists: " + name);
                }
                po.setName(name);
            }
        }
        if (description != null) {
            validateDescription(description);
            po.setDescription(description);
        }
        po.setUpdatedBy(RequestContext.currentUserId());
        userGroupDAO.save(po);
        Map<String, Object> newValue = snapshot(po);
        if (!oldValue.equals(newValue)) {
            adminAuditService.record(AuditTargetType.USER_GROUP, po.getId(), po.getName(),
                    AuditAction.UPDATE, oldValue, newValue);
        }
    }

    /** Deletes the group together with its memberships and every grant issued to the group. */
    @Transactional
    public void deleteGroup(String id) {
        permissionService.requireAdmin();
        rejectBuiltIn(id, "built-in group cannot be deleted");
        UserGroupPO po = requireGroup(id);
        Map<String, Object> oldValue = snapshot(po);
        memberDAO.deleteByGroupId(id);
        aclDAO.deleteByPrincipalTypeAndPrincipalId(PrincipalType.GROUP, id);
        userGroupDAO.delete(po);
        adminAuditService.record(AuditTargetType.USER_GROUP, id, po.getName(),
                AuditAction.DELETE, oldValue, null);
    }

    /** Lists members of a stored group, or every account for the built-in all-users group. */
    @Transactional(readOnly = true)
    public List<UserBriefVO> listMembers(String groupId) {
        permissionService.requireAdmin();
        List<UserPO> users;
        if (UserGroupService.ALL_USERS.equals(groupId)) {
            users = userRepository.findAll(Sort.by(Sort.Direction.ASC, "name"));
        } else {
            requireGroup(groupId);
            List<String> userIds = memberDAO.findByGroupId(groupId).stream()
                    .map(UserGroupMemberPO::getUserId)
                    .toList();
            users = userIds.isEmpty() ? List.of() : userRepository.findAllById(userIds);
        }
        return users.stream()
                .sorted(Comparator.comparing(UserPO::getName, String.CASE_INSENSITIVE_ORDER))
                .map(UserGroupAdminService::toBrief)
                .toList();
    }

    /** Adds the users that are not yet members; existing memberships are skipped. */
    @Transactional
    public void addMembers(String groupId, List<String> userIds) {
        permissionService.requireAdmin();
        rejectBuiltIn(groupId, "built-in group cannot change members");
        UserGroupPO group = requireGroup(groupId);
        List<String> distinctIds = userIds == null ? List.of()
                : userIds.stream().filter(Objects::nonNull).distinct().toList();
        if (distinctIds.isEmpty()) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, "user_ids");
        }
        Map<String, UserPO> existingUsers = new LinkedHashMap<>();
        userRepository.findAllById(distinctIds).forEach(user -> existingUsers.put(user.getId(), user));
        for (String userId : distinctIds) {
            if (!existingUsers.containsKey(userId)) {
                throw new DatiException(ErrorCode.INVALID_PARAMETER, "user_id");
            }
        }
        List<String> currentMemberIds = memberDAO.findByGroupId(groupId).stream()
                .map(UserGroupMemberPO::getUserId)
                .toList();
        String actor = RequestContext.currentUserId();
        for (String userId : distinctIds) {
            if (currentMemberIds.contains(userId)) {
                continue;
            }
            UserGroupMemberPO member = new UserGroupMemberPO();
            member.setGroupId(groupId);
            member.setUserId(userId);
            member.setCreatedBy(actor);
            member.setUpdatedBy(actor);
            memberDAO.save(member);
            adminAuditService.record(AuditTargetType.USER_GROUP_MEMBER, group.getId(), group.getName(),
                    AuditAction.CREATE, null, memberSnapshot(userId, existingUsers.get(userId)));
        }
    }

    @Transactional
    public void removeMember(String groupId, String userId) {
        permissionService.requireAdmin();
        rejectBuiltIn(groupId, "built-in group cannot change members");
        UserGroupPO group = requireGroup(groupId);
        UserGroupMemberPO member = memberDAO.findByGroupIdAndUserId(groupId, userId)
                .orElseThrow(() -> new DatiException(ErrorCode.NOT_FOUND));
        memberDAO.delete(member);
        UserPO user = userRepository.findById(userId).orElse(null);
        adminAuditService.record(AuditTargetType.USER_GROUP_MEMBER, group.getId(), group.getName(),
                AuditAction.DELETE, memberSnapshot(userId, user), null);
    }

    private UserGroupVO builtInGroup() {
        UserGroupVO vo = new UserGroupVO();
        vo.setId(UserGroupService.ALL_USERS);
        vo.setName(UserGroupService.ALL_USERS);
        vo.setMemberCount((int) userRepository.count());
        vo.setBuiltIn(true);
        return vo;
    }

    private Map<String, Long> memberCounts(List<String> groupIds) {
        if (groupIds.isEmpty()) {
            return Map.of();
        }
        Map<String, Long> counts = new LinkedHashMap<>();
        for (Object[] row : memberDAO.countByGroupIdIn(groupIds)) {
            counts.put((String) row[0], ((Number) row[1]).longValue());
        }
        return counts;
    }

    private UserGroupPO requireGroup(String id) {
        return userGroupDAO.findById(id)
                .orElseThrow(() -> new DatiException(ErrorCode.NOT_FOUND));
    }

    private static void rejectBuiltIn(String id, String message) {
        if (UserGroupService.ALL_USERS.equals(id)) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, message);
        }
    }

    private static String validateName(String rawName) {
        String name = rawName == null ? "" : rawName.trim();
        if (name.isEmpty()) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, "name");
        }
        if (name.length() > NAME_MAX_LENGTH) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, "name");
        }
        if (UserGroupService.ALL_USERS.equalsIgnoreCase(name)) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, "reserved user group name: " + UserGroupService.ALL_USERS);
        }
        return name;
    }

    private static void validateDescription(String description) {
        if (description != null && description.length() > DESCRIPTION_MAX_LENGTH) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, "description");
        }
    }

    private static UserBriefVO toBrief(UserPO po) {
        UserBriefVO vo = new UserBriefVO();
        vo.setId(po.getId());
        vo.setName(po.getName());
        vo.setDisplayName(po.getDisplayName());
        return vo;
    }

    private static Map<String, Object> snapshot(UserGroupPO po) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("name", po.getName());
        value.put("description", po.getDescription());
        return value;
    }

    private static Map<String, Object> memberSnapshot(String userId, UserPO user) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("user_id", userId);
        value.put("user_name", user == null ? null : user.getName());
        return value;
    }
}
