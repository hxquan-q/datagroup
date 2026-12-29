package com.dati.auth.domain.service;

import com.dati.auth.authentication.LoginContext;
import com.dati.auth.authentication.User;
import com.dati.auth.domain.model.LoginName;
import com.dati.auth.domain.model.LoginResult;
import com.dati.auth.domain.model.UserCredentialsRevokedEvent;
import com.dati.auth.domain.model.UserRole;
import com.dati.auth.domain.model.UserStatus;
import com.dati.auth.repository.dao.UserGroupDAO;
import com.dati.auth.repository.dao.UserGroupMemberDAO;
import com.dati.auth.repository.dao.UserRepository;
import com.dati.auth.repository.mapper.UserMapper;
import com.dati.auth.repository.po.UserGroupMemberPO;
import com.dati.auth.repository.po.UserGroupPO;
import com.dati.auth.repository.po.UserPO;
import com.dati.auth.server.pojo.CreateUserRequest;
import com.dati.auth.server.pojo.UpdateUserRequest;
import com.dati.auth.server.pojo.UserAccountVO;
import com.dati.auth.server.pojo.UserDepartmentCountVO;
import com.dati.auth.server.pojo.UserGroupBriefVO;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.base.pojo.PageReq;
import com.dati.base.pojo.PageResponse;
import com.dati.common.LikePattern;
import com.dati.permission.domain.model.AuditAction;
import com.dati.permission.domain.model.AuditTargetType;
import com.dati.permission.domain.service.AdminAuditService;
import com.dati.permission.domain.service.PermissionService;
import com.dati.permission.domain.service.UserAttributeService;
import com.dati.permission.repository.dao.UserAttributeDefDAO;
import com.dati.permission.repository.po.UserAttributeDefPO;
import com.dati.permission.repository.po.UserAttributeValuePO;
import jakarta.persistence.EntityManager;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Administrator account management (listing, creation, editing, enabling/disabling, password reset)
 * and the authenticated user's own password change. Profile organization and department are stored as
 * the built-in {@code org} and {@code dept} user attributes.
 */
@Service
public class UserAccountService {

    private static final String ORG_KEY = "org";
    private static final String DEPT_KEY = "dept";
    private static final Set<String> PROFILE_KEYS = Set.of(ORG_KEY, DEPT_KEY);
    static final int DISPLAY_NAME_MAX_LENGTH = 64;
    private static final char LIKE_ESCAPE = '!';

    private final UserRepository userRepository;
    private final BCryptPasswordEncoder passwordEncoder;
    private final PermissionService permissionService;
    private final AdminAuditService adminAuditService;
    private final UserAttributeService userAttributeService;
    private final UserAttributeDefDAO attributeDefDAO;
    private final UserGroupDAO userGroupDAO;
    private final UserGroupMemberDAO memberDAO;
    private final ApplicationEventPublisher eventPublisher;
    private final JwtTokenHelper jwtTokenHelper;
    private final LoginAttemptService loginAttempts;
    private final EntityManager entityManager;

    public UserAccountService(UserRepository userRepository,
                              BCryptPasswordEncoder passwordEncoder,
                              PermissionService permissionService,
                              AdminAuditService adminAuditService,
                              UserAttributeService userAttributeService,
                              UserAttributeDefDAO attributeDefDAO,
                              UserGroupDAO userGroupDAO,
                              UserGroupMemberDAO memberDAO,
                              ApplicationEventPublisher eventPublisher,
                              JwtTokenHelper jwtTokenHelper,
                              LoginAttemptService loginAttempts,
                              EntityManager entityManager) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.permissionService = permissionService;
        this.adminAuditService = adminAuditService;
        this.userAttributeService = userAttributeService;
        this.attributeDefDAO = attributeDefDAO;
        this.userGroupDAO = userGroupDAO;
        this.memberDAO = memberDAO;
        this.eventPublisher = eventPublisher;
        this.jwtTokenHelper = jwtTokenHelper;
        this.loginAttempts = loginAttempts;
        this.entityManager = entityManager;
    }

    /**
     * Paged account list with optional keyword, role, status, group, organization and department filters.
     * A true unassigned flag matches accounts without a non-blank value for that attribute, including when
     * the attribute definition itself is absent.
     */
    @Transactional(readOnly = true)
    public PageResponse<UserAccountVO> listUsers(PageReq pageReq, String keyword, UserRole role, UserStatus status,
                                                 String groupId, String org, String dept,
                                                 boolean unassignedOrg, boolean unassignedDept) {
        permissionService.requireAdmin();
        String normalizedKeyword = keyword == null ? "" : keyword.trim();
        String normalizedGroupId = groupId == null || groupId.isBlank() ? null : groupId.trim();
        boolean allUsersGroup = UserGroupService.ALL_USERS.equalsIgnoreCase(normalizedGroupId);
        String normalizedOrg = org == null ? "" : org.trim();
        String normalizedDept = dept == null ? "" : dept.trim();
        String orgDefId = (!normalizedOrg.isEmpty() || unassignedOrg)
                ? attributeDefId(ORG_KEY).orElse(null) : null;
        if (!normalizedOrg.isEmpty() && orgDefId == null) {
            return emptyPage(pageReq);
        }
        String deptDefId = (!normalizedDept.isEmpty() || unassignedDept)
                ? attributeDefId(DEPT_KEY).orElse(null) : null;
        if (!normalizedDept.isEmpty() && deptDefId == null) {
            return emptyPage(pageReq);
        }
        PageRequest pageable = PageRequest.of(pageReq.getPage() - 1, pageReq.getSize(),
                Sort.by(Sort.Direction.ASC, "name"));
        Specification<UserPO> specification = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (!normalizedKeyword.isEmpty()) {
                String pattern = "%" + LikePattern.escape(normalizedKeyword.toLowerCase(Locale.ROOT)) + "%";
                predicates.add(cb.or(
                        cb.like(cb.lower(root.<String>get("name")), pattern, LIKE_ESCAPE),
                        cb.like(cb.lower(root.<String>get("displayName")), pattern, LIKE_ESCAPE)));
            }
            if (role != null) {
                predicates.add(cb.equal(root.get("role"), role));
            }
            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }
            if (normalizedGroupId != null && !allUsersGroup) {
                predicates.add(groupExists(query, cb, root, normalizedGroupId));
            }
            if (orgDefId != null && !normalizedOrg.isEmpty()) {
                predicates.add(attributeExists(query, cb, root, orgDefId, normalizedOrg));
            }
            if (orgDefId != null && unassignedOrg) {
                predicates.add(attributeMissing(query, cb, root, orgDefId));
            }
            if (deptDefId != null && !normalizedDept.isEmpty()) {
                predicates.add(attributeExists(query, cb, root, deptDefId, normalizedDept));
            }
            if (deptDefId != null && unassignedDept) {
                predicates.add(attributeMissing(query, cb, root, deptDefId));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
        Page<UserPO> page = userRepository.findAll(specification, pageable);
        List<UserPO> content = page.getContent();
        List<String> userIds = content.stream().map(UserPO::getId).toList();
        Map<String, Map<String, String>> attributes = userIds.isEmpty()
                ? Map.of()
                : userAttributeService.attributeValuesByUser(userIds, PROFILE_KEYS);
        Map<String, List<UserGroupBriefVO>> groups = groupsByUser(userIds);
        List<UserAccountVO> rows = content.stream()
                .map(po -> toVO(po, attributes.getOrDefault(po.getId(), Map.of()),
                        groups.getOrDefault(po.getId(), List.of())))
                .toList();
        return PageResponse.of(new PageImpl<>(rows, pageable, page.getTotalElements()));
    }

    /**
     * Counts every account once in its exact trimmed (org, dept) bucket, where blank or missing values
     * map to null. Buckets sort by non-null org, then non-null dept, case-insensitively with natural-order ties.
     */
    @Transactional(readOnly = true)
    public List<UserDepartmentCountVO> departmentTree() {
        permissionService.requireAdmin();
        String orgDefId = attributeDefId(ORG_KEY).orElse(null);
        String deptDefId = attributeDefId(DEPT_KEY).orElse(null);
        List<String> defIds = new ArrayList<>(2);
        if (orgDefId != null) {
            defIds.add(orgDefId);
        }
        if (deptDefId != null) {
            defIds.add(deptDefId);
        }
        Map<String, String> orgByUser = new HashMap<>();
        Map<String, String> deptByUser = new HashMap<>();
        if (!defIds.isEmpty()) {
            List<Object[]> rows = entityManager.createQuery("""
                    select v.userId, v.attributeId, v.valueText from UserAttributeValuePO v
                    where v.attributeId in :attributeIds
                    """, Object[].class).setParameter("attributeIds", defIds).getResultList();
            for (Object[] row : rows) {
                String userId = (String) row[0];
                String attributeId = (String) row[1];
                String value = trimmedOrNull((String) row[2]);
                if (value == null) {
                    continue;
                }
                if (orgDefId != null && orgDefId.equals(attributeId)) {
                    orgByUser.put(userId, value);
                } else if (deptDefId != null && deptDefId.equals(attributeId)) {
                    deptByUser.put(userId, value);
                }
            }
        }
        Map<DepartmentBucket, Long> counts = new HashMap<>();
        for (UserPO po : userRepository.findAll()) {
            DepartmentBucket bucket = new DepartmentBucket(orgByUser.get(po.getId()), deptByUser.get(po.getId()));
            counts.merge(bucket, 1L, Long::sum);
        }
        Comparator<String> textOrder = Comparator.nullsLast(
                String.CASE_INSENSITIVE_ORDER.thenComparing(Comparator.naturalOrder()));
        Comparator<DepartmentBucket> bucketOrder = Comparator.comparing(DepartmentBucket::org, textOrder)
                .thenComparing(DepartmentBucket::dept, textOrder);
        return counts.entrySet().stream()
                .sorted(Map.Entry.comparingByKey(bucketOrder))
                .map(entry -> new UserDepartmentCountVO(
                        entry.getKey().org(), entry.getKey().dept(), entry.getValue()))
                .toList();
    }

    private record DepartmentBucket(String org, String dept) {
    }

    private static String trimmedOrNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    @Transactional
    public String createUser(CreateUserRequest request) {
        PreparedUser prepared = prepareUser(request);
        return persistUser(prepared, passwordEncoder.encode(request.getPassword()));
    }

    /**
     * Creates an account with a BCrypt hash encoded by the caller before this transaction started,
     * so bulk imports do not hold a database connection while hashing. Validation, status, role
     * default, audit entry and login-name normalization are the same as {@link #createUser(CreateUserRequest)}.
     */
    @Transactional
    public String createUser(CreateUserRequest request, String encodedPassword) {
        return persistUser(prepareUser(request), encodedPassword);
    }

    private PreparedUser prepareUser(CreateUserRequest request) {
        permissionService.requireAdmin();
        String actor = RequestContext.currentUserId();
        String name = LoginName.normalize(request.getName());
        if (name == null || name.isEmpty()) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, "name must not be blank");
        }
        if (userRepository.existsByName(name)) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, "user name already exists: " + name);
        }
        PasswordPolicy.requireValid(request.getPassword());
        List<String> groupIds = request.getGroupIds() == null ? List.of() : validateGroupIds(request.getGroupIds());
        String displayName = normalizedDisplayName(request.getDisplayName(), name);
        UserRole role = request.getRole() == null ? UserRole.USER : request.getRole();
        return new PreparedUser(actor, name, displayName, role, request.getOrg(), request.getDept(), groupIds);
    }

    private String persistUser(PreparedUser prepared, String encodedPassword) {
        User user = new User();
        user.setName(prepared.name());
        user.setDisplayName(prepared.displayName());
        user.setRole(prepared.role());
        user.setPasswordChangeRequired(true);
        UserPO po = UserMapper.toUserPO(user, encodedPassword);
        po.setStatus(UserStatus.ACTIVE);
        po.setCreatedBy(prepared.actor());
        po.setUpdatedBy(prepared.actor());
        UserPO saved = userRepository.save(po);

        Map<String, String> attributes = requestedAttributes(prepared.org(), prepared.dept());
        if (!attributes.isEmpty()) {
            userAttributeService.setUserAttributes(saved.getId(), attributes);
        }
        addGroupMemberships(saved.getId(), prepared.groupIds(), prepared.actor());
        adminAuditService.record(AuditTargetType.USER, saved.getId(), saved.getName(), AuditAction.CREATE,
                null, snapshot(saved, profileAttributes(saved.getId()), prepared.groupIds()));
        return saved.getId();
    }

    private record PreparedUser(String actor, String name, String displayName, UserRole role,
                                String org, String dept, List<String> groupIds) {
    }

    /** Partial update: null fields keep their stored value, a blank attribute clears it, null group ids keep membership. */
    @Transactional
    public void updateUser(String id, UpdateUserRequest request) {
        permissionService.requireAdmin();
        String actor = RequestContext.currentUserId();
        UserPO po = requireUser(id);
        List<String> requestedGroupIds = request.getGroupIds() == null ? null : validateGroupIds(request.getGroupIds());
        if (request.getRole() != null && request.getRole() != po.getRole()) {
            ensureRoleChangeAllowed(po, actor);
        }
        List<String> oldGroupIds = currentGroupIds(id);
        Map<String, Object> oldValue = snapshot(po, profileAttributes(id), oldGroupIds);
        if (request.getDisplayName() != null) {
            po.setDisplayName(normalizedDisplayName(request.getDisplayName(), po.getName()));
        }
        if (request.getRole() != null) {
            po.setRole(request.getRole());
        }
        Map<String, String> attributes = requestedAttributes(request.getOrg(), request.getDept());
        if (!attributes.isEmpty()) {
            userAttributeService.setUserAttributes(id, attributes);
        }
        if (requestedGroupIds != null) {
            replaceGroupMemberships(id, requestedGroupIds, actor);
        }
        po.setUpdatedBy(actor);
        userRepository.save(po);
        List<String> newGroupIds = requestedGroupIds == null ? oldGroupIds : requestedGroupIds;
        Map<String, Object> newValue = snapshot(po, profileAttributes(id), newGroupIds);
        if (!oldValue.equals(newValue)) {
            adminAuditService.record(AuditTargetType.USER, id, po.getName(), AuditAction.UPDATE,
                    oldValue, newValue);
        }
    }

    @Transactional
    public void changeStatus(String id, UserStatus status) {
        permissionService.requireAdmin();
        if (status == null) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, "status");
        }
        String actor = RequestContext.currentUserId();
        UserPO po = requireUser(id);
        if (po.getStatus() == status) {
            return;
        }
        if (status == UserStatus.DISABLED) {
            if (po.getId().equals(actor)) {
                throw new DatiException(ErrorCode.AUTH_ADMIN_ACCOUNT_PROTECTED);
            }
            if (po.getRole() == UserRole.ADMIN && po.getStatus() == UserStatus.ACTIVE) {
                ensureOtherActiveAdmin(po.getId());
            }
        }
        Map<String, Object> oldValue = snapshot(po, profileAttributes(id), currentGroupIds(id));
        po.setStatus(status);
        po.setUpdatedBy(actor);
        userRepository.save(po);
        AuditAction action = status == UserStatus.DISABLED ? AuditAction.DISABLE : AuditAction.ENABLE;
        adminAuditService.record(AuditTargetType.USER, id, po.getName(), action, oldValue,
                snapshot(po, profileAttributes(id), currentGroupIds(id)));
    }

    /**
     * Replaces the password, keeps old web sessions invalid, clears lock state, requires a password change
     * on next login and revokes every API key through {@link UserCredentialsRevokedEvent}.
     */
    @Transactional
    public String resetPassword(String id, String password) {
        permissionService.requireAdmin();
        UserPO po = requireUser(id);
        PasswordPolicy.requireValid(password);
        String actor = RequestContext.currentUserId();
        int updated = userRepository.resetCredentials(id, passwordEncoder.encode(password), actor, Instant.now());
        if (updated == 0) {
            throw new DatiException(ErrorCode.NOT_FOUND);
        }
        eventPublisher.publishEvent(new UserCredentialsRevokedEvent(id));
        Map<String, Object> newValue = new LinkedHashMap<>();
        newValue.put("must_change_password", true);
        newValue.put("api_keys_revoked", true);
        adminAuditService.record(AuditTargetType.USER, id, po.getName(), AuditAction.RESET_PASSWORD,
                null, newValue);
        return id;
    }

    /**
     * Changes the authenticated user's own password and returns a new bearer token for the bumped
     * credential version. A wrong current password counts toward the login lock and is logged;
     * a locked account is rejected before the current password is checked, and a lock set before
     * the update commits is reported the same way with a LOCKED login log.
     *
     * <p>When the guarded update in {@link UserRepository#changePassword} matches no row, the
     * follow-up decision reads the user with a row lock rather than trusting the entity loaded
     * earlier. Two conditions make that read see the current row: the
     * {@code @Modifying(clearAutomatically = true)} update clears the persistence context after the
     * update, and callers invoke this method without an enclosing transaction. The clearing drops
     * this method's earlier {@code po} entity; an enclosing transaction would also have its managed
     * entities cleared by the update, so such a caller must not exist. Without an enclosing
     * transaction the {@code @Transactional} boundary starts a transaction whose snapshot is taken
     * by this method's own first read. Under MySQL/MariaDB at REPEATABLE READ or at the default
     * READ COMMITTED level, the locking read returns the latest committed lock, so the decision
     * does not depend on which of those two isolation levels applies. Under PostgreSQL configured
     * with REPEATABLE READ, a concurrent commit that changed the user makes the update or the
     * locking read fail with a serialization failure (SQLSTATE 40001) instead of returning an old
     * snapshot; the password change does not commit. API keys are not revoked by a self-service
     * change.
     */
    @Transactional
    public String changeOwnPassword(String currentPassword, String newPassword) {
        User current = RequestContext.getUser();
        if (current == null || current.getId() == null) {
            throw new DatiException(ErrorCode.AUTH_TOKEN_INVALID);
        }
        UserPO po = userRepository.findById(current.getId())
                .orElseThrow(() -> new DatiException(ErrorCode.AUTH_TOKEN_INVALID));
        if (loginAttempts.isLocked(po)) {
            loginAttempts.record(LoginResult.LOCKED, po.getName(), po.getId(), currentLoginContext());
            throw new DatiException(ErrorCode.AUTH_CURRENT_PASSWORD_INCORRECT);
        }
        if (currentPassword == null
                || currentPassword.getBytes(StandardCharsets.UTF_8).length > PasswordPolicy.MAX_UTF8_BYTES
                || !passwordEncoder.matches(currentPassword, po.getPassword())) {
            loginAttempts.record(LoginResult.BAD_PASSWORD, po.getName(), po.getId(), currentLoginContext());
            throw new DatiException(ErrorCode.AUTH_CURRENT_PASSWORD_INCORRECT);
        }
        PasswordPolicy.requireValid(newPassword);
        int expectedVersion = po.getCredentialVersion();
        int updated = userRepository.changePassword(po.getId(), passwordEncoder.encode(newPassword),
                expectedVersion, Instant.now());
        if (updated == 0) {
            UserPO currentState = userRepository.findByIdForUpdate(po.getId()).orElse(null);
            if (currentState != null && loginAttempts.isLocked(currentState)) {
                loginAttempts.record(LoginResult.LOCKED, currentState.getName(), currentState.getId(),
                        currentLoginContext());
                throw new DatiException(ErrorCode.AUTH_CURRENT_PASSWORD_INCORRECT);
            }
            throw new DatiException(ErrorCode.AUTH_TOKEN_INVALID);
        }
        int nextVersion = expectedVersion + 1;
        Map<String, Object> newValue = new LinkedHashMap<>();
        newValue.put("must_change_password", false);
        adminAuditService.record(AuditTargetType.USER, po.getId(), po.getName(), AuditAction.CHANGE_PASSWORD,
                null, newValue);
        return jwtTokenHelper.generateToken(po.getId(), nextVersion);
    }

    private void ensureRoleChangeAllowed(UserPO target, String actor) {
        if (target.getId().equals(actor)) {
            throw new DatiException(ErrorCode.AUTH_ADMIN_ACCOUNT_PROTECTED);
        }
        if (target.getRole() == UserRole.ADMIN && target.getStatus() == UserStatus.ACTIVE) {
            ensureOtherActiveAdmin(target.getId());
        }
    }

    private void ensureOtherActiveAdmin(String targetId) {
        List<UserPO> activeAdmins = userRepository.findByRoleAndStatusForUpdate(
                UserRole.ADMIN, UserStatus.ACTIVE);
        boolean anotherActiveAdmin = activeAdmins.stream()
                .anyMatch(admin -> !admin.getId().equals(targetId));
        if (!anotherActiveAdmin) {
            throw new DatiException(ErrorCode.AUTH_ADMIN_ACCOUNT_PROTECTED);
        }
    }

    private UserPO requireUser(String id) {
        if (id == null) {
            throw new DatiException(ErrorCode.NOT_FOUND);
        }
        return userRepository.findById(id)
                .orElseThrow(() -> new DatiException(ErrorCode.NOT_FOUND));
    }

    private List<String> validateGroupIds(List<String> rawIds) {
        Set<String> distinct = new LinkedHashSet<>();
        for (String value : rawIds) {
            if (value == null || value.isBlank()) {
                throw new DatiException(ErrorCode.INVALID_PARAMETER,
                        "group_ids must not contain blank values");
            }
            distinct.add(value.trim());
        }
        if (distinct.isEmpty()) {
            return List.of();
        }
        List<String> ids = distinct.stream().sorted().toList();
        Map<String, UserGroupPO> groups = userGroupDAO.findAllById(ids).stream()
                .collect(Collectors.toMap(UserGroupPO::getId, group -> group));
        for (String id : ids) {
            if (!groups.containsKey(id)) {
                throw new DatiException(ErrorCode.INVALID_PARAMETER, "unknown user group: " + id);
            }
        }
        return ids;
    }

    private void addGroupMemberships(String userId, List<String> groupIds, String actor) {
        for (String groupId : groupIds) {
            saveMembership(userId, groupId, actor);
        }
    }

    private void replaceGroupMemberships(String userId, List<String> groupIds, String actor) {
        List<UserGroupMemberPO> existing = memberDAO.findByUserId(userId);
        Set<String> currentIds = existing.stream()
                .map(UserGroupMemberPO::getGroupId)
                .collect(Collectors.toSet());
        for (UserGroupMemberPO member : existing) {
            if (!groupIds.contains(member.getGroupId())) {
                memberDAO.delete(member);
            }
        }
        for (String groupId : groupIds) {
            if (!currentIds.contains(groupId)) {
                saveMembership(userId, groupId, actor);
            }
        }
    }

    private void saveMembership(String userId, String groupId, String actor) {
        UserGroupMemberPO member = new UserGroupMemberPO();
        member.setGroupId(groupId);
        member.setUserId(userId);
        member.setCreatedBy(actor);
        member.setUpdatedBy(actor);
        memberDAO.save(member);
    }

    private List<String> currentGroupIds(String userId) {
        return memberDAO.findByUserId(userId).stream()
                .map(UserGroupMemberPO::getGroupId)
                .sorted()
                .toList();
    }

    private Map<String, List<UserGroupBriefVO>> groupsByUser(Collection<String> userIds) {
        if (userIds.isEmpty()) {
            return Map.of();
        }
        List<UserGroupMemberPO> memberships = memberDAO.findByUserIdIn(userIds);
        if (memberships.isEmpty()) {
            return Map.of();
        }
        Set<String> groupIds = memberships.stream()
                .map(UserGroupMemberPO::getGroupId)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        Map<String, String> groupNames = userGroupDAO.findAllById(groupIds).stream()
                .collect(Collectors.toMap(UserGroupPO::getId, UserGroupPO::getName));
        Map<String, List<UserGroupBriefVO>> result = new LinkedHashMap<>();
        for (UserGroupMemberPO membership : memberships) {
            String name = groupNames.get(membership.getGroupId());
            if (name == null) {
                continue;
            }
            UserGroupBriefVO brief = new UserGroupBriefVO();
            brief.setId(membership.getGroupId());
            brief.setName(name);
            result.computeIfAbsent(membership.getUserId(), ignored -> new ArrayList<>()).add(brief);
        }
        Comparator<UserGroupBriefVO> order = Comparator
                .comparing(UserGroupBriefVO::getName, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(UserGroupBriefVO::getId);
        result.values().forEach(list -> list.sort(order));
        return result;
    }

    private UserAccountVO toVO(UserPO po, Map<String, String> attributes, List<UserGroupBriefVO> groups) {
        UserAccountVO vo = new UserAccountVO();
        vo.setId(po.getId());
        vo.setName(po.getName());
        vo.setDisplayName(po.getDisplayName());
        vo.setRole(po.getRole());
        vo.setStatus(po.getStatus());
        vo.setLockedUntil(po.getLockedUntil());
        vo.setLastLoginAt(po.getLastLoginAt());
        vo.setOrg(attributes.get(ORG_KEY));
        vo.setDept(attributes.get(DEPT_KEY));
        vo.setGroups(new ArrayList<>(groups));
        return vo;
    }

    private Optional<String> attributeDefId(String key) {
        return attributeDefDAO.findByAttributeKey(key).map(UserAttributeDefPO::getId);
    }

    private Map<String, String> profileAttributes(String userId) {
        Map<String, String> values = userAttributeService
                .attributeValuesByUser(List.of(userId), PROFILE_KEYS)
                .get(userId);
        return values == null ? Map.of() : values;
    }

    private Map<String, String> requestedAttributes(String org, String dept) {
        Map<String, String> values = new LinkedHashMap<>();
        if (org != null) {
            values.put(ORG_KEY, org);
        }
        if (dept != null) {
            values.put(DEPT_KEY, dept);
        }
        return values;
    }

    private Map<String, Object> snapshot(UserPO po, Map<String, String> attributes, List<String> groupIds) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("name", po.getName());
        value.put("display_name", po.getDisplayName());
        value.put("role", po.getRole().name());
        value.put("status", po.getStatus().name());
        value.put("org", attributes.get(ORG_KEY));
        value.put("dept", attributes.get(DEPT_KEY));
        value.put("group_ids", groupIds);
        return value;
    }

    private static String normalizedDisplayName(String rawDisplayName, String fallback) {
        if (rawDisplayName == null || rawDisplayName.isBlank()) {
            return fallback;
        }
        String trimmed = rawDisplayName.trim();
        if (trimmed.length() > DISPLAY_NAME_MAX_LENGTH) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER,
                    "display_name exceeds " + DISPLAY_NAME_MAX_LENGTH + " characters");
        }
        return trimmed;
    }

    private static LoginContext currentLoginContext() {
        RequestContext.ClientCall call = RequestContext.clientCall();
        if (call == null) {
            return new LoginContext(null, null, null);
        }
        return new LoginContext(call.clientIp(), call.peerIp(), call.userAgent());
    }

    private static Predicate groupExists(CriteriaQuery<?> query, CriteriaBuilder cb, Root<UserPO> root,
                                         String groupId) {
        Subquery<Integer> sub = query.subquery(Integer.class);
        Root<UserGroupMemberPO> member = sub.from(UserGroupMemberPO.class);
        sub.select(cb.literal(1))
                .where(cb.equal(member.get("userId"), root.get("id")),
                        cb.equal(member.get("groupId"), groupId));
        return cb.exists(sub);
    }

    private static Predicate attributeExists(CriteriaQuery<?> query, CriteriaBuilder cb, Root<UserPO> root,
                                             String attributeId, String value) {
        Subquery<Integer> sub = query.subquery(Integer.class);
        Root<UserAttributeValuePO> attribute = sub.from(UserAttributeValuePO.class);
        sub.select(cb.literal(1))
                .where(cb.equal(attribute.get("userId"), root.get("id")),
                        cb.equal(attribute.get("attributeId"), attributeId),
                        cb.equal(attribute.get("valueText"), value));
        return cb.exists(sub);
    }

    private static Predicate attributeMissing(CriteriaQuery<?> query, CriteriaBuilder cb, Root<UserPO> root,
                                              String attributeId) {
        Subquery<Integer> sub = query.subquery(Integer.class);
        Root<UserAttributeValuePO> attribute = sub.from(UserAttributeValuePO.class);
        sub.select(cb.literal(1))
                .where(cb.equal(attribute.get("userId"), root.get("id")),
                        cb.equal(attribute.get("attributeId"), attributeId),
                        cb.notEqual(cb.trim(attribute.get("valueText")), ""));
        return cb.not(cb.exists(sub));
    }

    private static PageResponse<UserAccountVO> emptyPage(PageReq pageReq) {
        PageRequest pageable = PageRequest.of(pageReq.getPage() - 1, pageReq.getSize(),
                Sort.by(Sort.Direction.ASC, "name"));
        return PageResponse.of(Page.<UserAccountVO>empty(pageable));
    }
}
