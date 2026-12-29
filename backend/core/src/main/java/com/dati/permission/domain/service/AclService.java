package com.dati.permission.domain.service;

import com.dati.auth.authentication.User;
import com.dati.auth.domain.service.UserGroupService;
import com.dati.auth.domain.service.UserService;
import com.dati.auth.repository.dao.UserGroupDAO;
import com.dati.auth.repository.dao.UserGroupMemberDAO;
import com.dati.auth.repository.po.UserGroupPO;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.permission.domain.model.AuditAction;
import com.dati.permission.domain.model.AuditTargetType;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.model.PrincipalType;
import com.dati.permission.domain.model.ResourceAcl;
import com.dati.permission.domain.model.ResourceType;
import com.dati.permission.repository.dao.ResourceAclDAO;
import com.dati.permission.repository.mapper.ResourceAclMapper;
import com.dati.permission.repository.po.ResourceAclPO;
import com.dati.permission.server.pojo.BatchGrantResponse;
import com.dati.permission.server.pojo.UserSubjectSourceVO;
import com.dati.permission.server.pojo.UserSubjectVO;
import com.dati.semantic.repository.dao.SubjectDAO;
import com.dati.semantic.repository.po.SubjectPO;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Subject grants ("askable" = {@link Permission#VIEW}). Phase one accepts only {@link ResourceType#SUBJECT};
 * grants, revocations and listings require an administrator and are written to the admin audit trail.
 */
@Service
public class AclService {

    private final ResourceAclDAO aclDAO;
    private final UserService userService;
    private final SubjectDAO subjectDAO;
    private final UserGroupDAO userGroupDAO;
    private final UserGroupMemberDAO memberDAO;
    private final UserGroupService userGroupService;
    private final PermissionService permissionService;
    private final AdminAuditService adminAuditService;

    public AclService(ResourceAclDAO aclDAO,
                      UserService userService,
                      SubjectDAO subjectDAO,
                      UserGroupDAO userGroupDAO,
                      UserGroupMemberDAO memberDAO,
                      UserGroupService userGroupService,
                      PermissionService permissionService,
                      AdminAuditService adminAuditService) {
        this.aclDAO = aclDAO;
        this.userService = userService;
        this.subjectDAO = subjectDAO;
        this.userGroupDAO = userGroupDAO;
        this.memberDAO = memberDAO;
        this.userGroupService = userGroupService;
        this.permissionService = permissionService;
        this.adminAuditService = adminAuditService;
    }

    /** Creates or overwrites the grant with the fixed askable permission and audits the change. */
    @Transactional
    public String grant(ResourceType type, String resourceId, PrincipalType principalType, String principalId) {
        permissionService.requireAdmin();
        requireSubjectType(type);
        SubjectPO subject = requireSubject(resourceId);
        validatePrincipal(principalType, principalId);
        ResourceAclPO existing = aclDAO.findByResourceTypeAndResourceIdAndPrincipalTypeAndPrincipalId(
                ResourceType.SUBJECT, resourceId, principalType, principalId).orElse(null);
        Map<String, Object> oldValue = existing == null ? null : grantSnapshot(existing);
        boolean isNew = existing == null;
        ResourceAclPO po = isNew ? new ResourceAclPO() : existing;
        String actor = RequestContext.currentUserId();
        Instant now = Instant.now();
        po.setResourceType(ResourceType.SUBJECT);
        po.setResourceId(resourceId);
        po.setPrincipalType(principalType);
        po.setPrincipalId(principalId);
        po.setPermission(Permission.VIEW);
        po.setCreatedBy(actor);
        if (isNew) {
            po.setCreatedAt(now);
        }
        po.setUpdatedBy(actor);
        po.setUpdatedAt(now);
        ResourceAclPO saved = aclDAO.save(po);
        if (!isNew) {
            aclDAO.refreshCreatedAt(saved.getId(), now);
        }
        adminAuditService.record(AuditTargetType.SUBJECT_GRANT, resourceId, subject.getName(),
                AuditAction.CREATE, oldValue, grantSnapshot(saved));
        return saved.getId();
    }

    @Transactional
    public void revoke(ResourceType type, String resourceId, PrincipalType principalType, String principalId) {
        permissionService.requireAdmin();
        requireSubjectType(type);
        SubjectPO subject = requireSubject(resourceId);
        Optional<ResourceAclPO> existing = aclDAO.findByResourceTypeAndResourceIdAndPrincipalTypeAndPrincipalId(
                ResourceType.SUBJECT, resourceId, principalType, principalId);
        if (existing.isEmpty()) {
            return;
        }
        Map<String, Object> oldValue = grantSnapshot(existing.get());
        aclDAO.deleteByResourceTypeAndResourceIdAndPrincipalTypeAndPrincipalId(
                ResourceType.SUBJECT, resourceId, principalType, principalId);
        adminAuditService.record(AuditTargetType.SUBJECT_GRANT, resourceId, subject.getName(),
                AuditAction.DELETE, oldValue, null);
    }

    /**
     * Grants and revokes subject VIEW permissions for one principal in one transaction. Subject ids are
     * trimmed and deduplicated in request order, null lists are treated as empty, and null or blank entries
     * and ids present in both lists are rejected. The principal and every target subject are validated
     * before any row is written. Existing grants and absent revocations are skipped without audit entries.
     */
    @Transactional
    public BatchGrantResponse batchGrants(ResourceType type, PrincipalType principalType, String principalId,
                                          List<String> grantSubjectIds, List<String> revokeSubjectIds) {
        permissionService.requireAdmin();
        requireSubjectType(type);
        List<String> grants = normalizeSubjectIds(grantSubjectIds);
        List<String> revokes = normalizeSubjectIds(revokeSubjectIds);
        Set<String> grantSet = new HashSet<>(grants);
        for (String id : revokes) {
            if (grantSet.contains(id)) {
                throw new DatiException(ErrorCode.INVALID_PARAMETER,
                        "subject_id in both grant_subject_ids and revoke_subject_ids: " + id);
            }
        }
        validatePrincipal(principalType, principalId);
        if (grants.isEmpty() && revokes.isEmpty()) {
            return new BatchGrantResponse(0, 0);
        }

        Set<String> allIds = new LinkedHashSet<>(grants);
        allIds.addAll(revokes);
        Map<String, SubjectPO> subjectsById = subjectDAO.findAllById(allIds).stream()
                .collect(Collectors.toMap(SubjectPO::getId, subject -> subject));
        for (String id : allIds) {
            if (!subjectsById.containsKey(id)) {
                throw new DatiException(ErrorCode.SM_SUBJECT_NOT_FOUND, id);
            }
        }

        Map<String, ResourceAclPO> existingBySubject = new HashMap<>();
        for (ResourceAclPO row : aclDAO.findByResourceTypeAndPrincipalTypeAndPrincipalIdOrderByCreatedAtDesc(
                ResourceType.SUBJECT, principalType, principalId)) {
            existingBySubject.put(row.getResourceId(), row);
        }

        String actor = RequestContext.currentUserId();
        int grantedCount = 0;
        for (String id : grants) {
            if (existingBySubject.containsKey(id)) {
                continue;
            }
            Instant now = Instant.now();
            ResourceAclPO po = new ResourceAclPO();
            po.setResourceType(ResourceType.SUBJECT);
            po.setResourceId(id);
            po.setPrincipalType(principalType);
            po.setPrincipalId(principalId);
            po.setPermission(Permission.VIEW);
            po.setCreatedBy(actor);
            po.setCreatedAt(now);
            po.setUpdatedBy(actor);
            po.setUpdatedAt(now);
            ResourceAclPO saved = aclDAO.save(po);
            existingBySubject.put(id, saved);
            adminAuditService.record(AuditTargetType.SUBJECT_GRANT, id, subjectsById.get(id).getName(),
                    AuditAction.CREATE, null, grantSnapshot(saved));
            grantedCount++;
        }

        int revokedCount = 0;
        for (String id : revokes) {
            ResourceAclPO existing = existingBySubject.remove(id);
            if (existing == null) {
                continue;
            }
            Map<String, Object> oldValue = grantSnapshot(existing);
            aclDAO.deleteByResourceTypeAndResourceIdAndPrincipalTypeAndPrincipalId(
                    ResourceType.SUBJECT, id, principalType, principalId);
            adminAuditService.record(AuditTargetType.SUBJECT_GRANT, id, subjectsById.get(id).getName(),
                    AuditAction.DELETE, oldValue, null);
            revokedCount++;
        }
        return new BatchGrantResponse(grantedCount, revokedCount);
    }

    private static List<String> normalizeSubjectIds(List<String> rawIds) {
        if (rawIds == null || rawIds.isEmpty()) {
            return List.of();
        }
        Set<String> distinct = new LinkedHashSet<>();
        for (String id : rawIds) {
            if (id == null || id.isBlank()) {
                throw new DatiException(ErrorCode.INVALID_PARAMETER,
                        "subject ids must not contain null or blank values");
            }
            distinct.add(id.trim());
        }
        return List.copyOf(distinct);
    }

    /** Lists the grants of one subject with principal and grantor details. */
    @Transactional(readOnly = true)
    public List<ResourceAcl> list(ResourceType type, String resourceId) {
        permissionService.requireAdmin();
        requireSubjectType(type);
        requireSubject(resourceId);
        List<ResourceAcl> acls = aclDAO.findByResourceTypeAndResourceId(ResourceType.SUBJECT, resourceId).stream()
                .map(ResourceAclMapper::toModel)
                .toList();
        fillPrincipalDetails(acls);
        return acls;
    }

    /** Lists the subject grants issued to one user, group or the built-in all-users group. */
    @Transactional(readOnly = true)
    public List<ResourceAcl> listByPrincipal(PrincipalType principalType, String principalId) {
        permissionService.requireAdmin();
        validatePrincipal(principalType, principalId);
        List<ResourceAcl> acls = aclDAO.findByResourceTypeAndPrincipalTypeAndPrincipalIdOrderByCreatedAtDesc(
                        ResourceType.SUBJECT, principalType, principalId).stream()
                .map(ResourceAclMapper::toModel)
                .toList();
        fillResourceAndCreatorNames(acls);
        return acls;
    }

    /** Lists every subject a user may ask about, grouped by subject, with each grant source. */
    @Transactional(readOnly = true)
    public List<UserSubjectVO> listUserSubjects(String userId) {
        permissionService.requireAdmin();
        User user = userService.getUserMap(List.of(userId)).get(userId);
        if (user == null) {
            throw new DatiException(ErrorCode.NOT_FOUND);
        }
        String userName = displayName(user);
        Set<String> groupIds = userGroupService.groupIdsOf(userId);
        List<ResourceAclPO> rows = new ArrayList<>();
        rows.addAll(aclDAO.findByResourceTypeAndPrincipalTypeAndPrincipalIdOrderByCreatedAtDesc(
                ResourceType.SUBJECT, PrincipalType.USER, userId));
        rows.addAll(aclDAO.findByResourceTypeAndPrincipalTypeAndPrincipalIdIn(
                ResourceType.SUBJECT, PrincipalType.GROUP, groupIds));
        if (rows.isEmpty()) {
            return List.of();
        }
        Set<String> realGroupIds = groupIds.stream()
                .filter(groupId -> !PrincipalType.ALL_USERS.equals(groupId))
                .collect(Collectors.toCollection(HashSet::new));
        Map<String, String> groupNames = new HashMap<>();
        if (!realGroupIds.isEmpty()) {
            userGroupDAO.findAllById(realGroupIds)
                    .forEach(group -> groupNames.put(group.getId(), group.getName()));
        }
        Map<String, List<ResourceAclPO>> rowsBySubject = new LinkedHashMap<>();
        for (ResourceAclPO row : rows) {
            rowsBySubject.computeIfAbsent(row.getResourceId(), key -> new ArrayList<>()).add(row);
        }
        Map<String, SubjectPO> subjects = subjectDAO.findAllById(rowsBySubject.keySet()).stream()
                .collect(Collectors.toMap(SubjectPO::getId, subject -> subject));
        List<UserSubjectVO> result = new ArrayList<>();
        for (Map.Entry<String, List<ResourceAclPO>> entry : rowsBySubject.entrySet()) {
            SubjectPO subject = subjects.get(entry.getKey());
            if (subject == null) {
                continue;
            }
            UserSubjectVO vo = new UserSubjectVO();
            vo.setSubjectId(subject.getId());
            vo.setSubjectName(subject.getName());
            vo.setSources(buildSources(entry.getValue(), userId, userName, groupNames));
            result.add(vo);
        }
        result.sort(Comparator.comparing(UserSubjectVO::getSubjectName, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(UserSubjectVO::getSubjectId));
        return result;
    }

    private static void requireSubjectType(ResourceType type) {
        if (type != ResourceType.SUBJECT) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER,
                    "resource type " + type + " is not supported; only SUBJECT can be granted");
        }
    }

    private SubjectPO requireSubject(String resourceId) {
        return subjectDAO.findById(resourceId)
                .orElseThrow(() -> new DatiException(ErrorCode.SM_SUBJECT_NOT_FOUND, resourceId));
    }

    private void validatePrincipal(PrincipalType principalType, String principalId) {
        if (principalType == PrincipalType.USER) {
            if (!userService.getUserMap(List.of(principalId)).containsKey(principalId)) {
                throw new DatiException(ErrorCode.INVALID_PARAMETER, "principal_id");
            }
            return;
        }
        if (!PrincipalType.ALL_USERS.equals(principalId) && !userGroupDAO.existsById(principalId)) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, "principal_id");
        }
    }

    private void fillPrincipalDetails(List<ResourceAcl> acls) {
        if (acls.isEmpty()) {
            return;
        }
        Set<String> lookupUserIds = new HashSet<>();
        Set<String> groupIds = new HashSet<>();
        boolean includesAllUsers = false;
        for (ResourceAcl acl : acls) {
            if (acl.getPrincipalType() == PrincipalType.USER) {
                lookupUserIds.add(acl.getPrincipalId());
            } else if (acl.getPrincipalType() == PrincipalType.GROUP) {
                if (PrincipalType.ALL_USERS.equals(acl.getPrincipalId())) {
                    includesAllUsers = true;
                } else {
                    groupIds.add(acl.getPrincipalId());
                }
            }
            if (acl.getCreatedBy() != null) {
                lookupUserIds.add(acl.getCreatedBy());
            }
        }
        Map<String, User> userMap = userService.getUserMap(lookupUserIds);
        Map<String, UserGroupPO> groups = groupIds.isEmpty()
                ? Map.of()
                : userGroupDAO.findAllById(groupIds).stream()
                        .collect(Collectors.toMap(UserGroupPO::getId, group -> group));
        Map<String, Long> memberCounts = new LinkedHashMap<>();
        if (!groupIds.isEmpty()) {
            for (Object[] row : memberDAO.countByGroupIdIn(groupIds)) {
                memberCounts.put((String) row[0], ((Number) row[1]).longValue());
            }
        }
        int allUserCount = includesAllUsers ? (int) userService.countUsers() : 0;
        for (ResourceAcl acl : acls) {
            if (acl.getPrincipalType() == PrincipalType.USER) {
                User principal = userMap.get(acl.getPrincipalId());
                if (principal != null) {
                    acl.setPrincipalName(displayName(principal));
                    acl.setLoginName(principal.getName());
                }
            } else if (acl.getPrincipalType() == PrincipalType.GROUP) {
                if (PrincipalType.ALL_USERS.equals(acl.getPrincipalId())) {
                    acl.setPrincipalName(PrincipalType.ALL_USERS);
                    acl.setMemberCount(allUserCount);
                } else {
                    UserGroupPO group = groups.get(acl.getPrincipalId());
                    if (group != null) {
                        acl.setPrincipalName(group.getName());
                    }
                    acl.setMemberCount(memberCounts.getOrDefault(acl.getPrincipalId(), 0L).intValue());
                }
            }
            User creator = userMap.get(acl.getCreatedBy());
            if (creator != null) {
                acl.setCreatedByName(displayName(creator));
            }
        }
    }

    private void fillResourceAndCreatorNames(List<ResourceAcl> acls) {
        if (acls.isEmpty()) {
            return;
        }
        Set<String> subjectIds = acls.stream()
                .map(ResourceAcl::getResourceId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Map<String, SubjectPO> subjects = subjectDAO.findAllById(subjectIds).stream()
                .collect(Collectors.toMap(SubjectPO::getId, subject -> subject));
        Set<String> creatorIds = acls.stream()
                .map(ResourceAcl::getCreatedBy)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Map<String, User> creators = userService.getUserMap(creatorIds);
        for (ResourceAcl acl : acls) {
            SubjectPO subject = subjects.get(acl.getResourceId());
            if (subject != null) {
                acl.setResourceName(subject.getName());
            }
            User creator = creators.get(acl.getCreatedBy());
            if (creator != null) {
                acl.setCreatedByName(displayName(creator));
            }
        }
    }

    private static List<UserSubjectSourceVO> buildSources(List<ResourceAclPO> rows, String userId, String userName,
                                                          Map<String, String> groupNames) {
        Map<String, UserSubjectSourceVO> sources = new LinkedHashMap<>();
        for (ResourceAclPO row : rows) {
            if (row.getPrincipalType() == PrincipalType.USER) {
                sources.computeIfAbsent("USER:" + row.getPrincipalId(),
                        key -> source("USER", userId, userName));
            } else if (row.getPrincipalType() == PrincipalType.GROUP) {
                String groupId = row.getPrincipalId();
                String groupName = PrincipalType.ALL_USERS.equals(groupId)
                        ? PrincipalType.ALL_USERS
                        : groupNames.getOrDefault(groupId, groupId);
                sources.computeIfAbsent("GROUP:" + groupId, key -> source("GROUP", groupId, groupName));
            }
        }
        List<UserSubjectSourceVO> ordered = new ArrayList<>(sources.values());
        ordered.sort(Comparator.comparingInt(AclService::sourceRank)
                .thenComparing(UserSubjectSourceVO::getPrincipalName, Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER))
                .thenComparing(UserSubjectSourceVO::getPrincipalId));
        return ordered;
    }

    private static int sourceRank(UserSubjectSourceVO source) {
        if ("USER".equals(source.getPrincipalType())) {
            return 0;
        }
        return PrincipalType.ALL_USERS.equals(source.getPrincipalId()) ? 2 : 1;
    }

    private static UserSubjectSourceVO source(String principalType, String principalId, String principalName) {
        UserSubjectSourceVO source = new UserSubjectSourceVO();
        source.setPrincipalType(principalType);
        source.setPrincipalId(principalId);
        source.setPrincipalName(principalName);
        return source;
    }

    private static Map<String, Object> grantSnapshot(ResourceAclPO po) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("principal_type", po.getPrincipalType().name());
        value.put("principal_id", po.getPrincipalId());
        value.put("permission", po.getPermission().name());
        return value;
    }

    private static String displayName(User user) {
        return user.getDisplayName() != null ? user.getDisplayName() : user.getName();
    }
}
