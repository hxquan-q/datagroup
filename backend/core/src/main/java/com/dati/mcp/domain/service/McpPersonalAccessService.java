package com.dati.mcp.domain.service;

import com.dati.auth.authentication.User;
import com.dati.auth.domain.service.UserGroupService;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.datasource.repository.dao.DataSourceDAO;
import com.dati.datasource.repository.po.DataSourcePO;
import com.dati.mcp.domain.model.McpServiceStatus;
import com.dati.mcp.repository.dao.McpServiceDAO;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.model.PrincipalType;
import com.dati.permission.domain.model.ResourceType;
import com.dati.permission.domain.service.PermissionService;
import com.dati.permission.repository.dao.ResourceAclDAO;
import com.dati.permission.repository.po.ResourceAclPO;
import com.dati.semantic.repository.dao.SubjectDAO;
import com.dati.semantic.repository.po.SubjectPO;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class McpPersonalAccessService {
    public enum GrantSource { USER, GROUP, ALL_USERS, ADMIN }

    public record QueryableTopic(String id, String name, String dataSourceName, Set<GrantSource> grantSources) {}

    public record PersonalAccess(String id, String name, String code, McpServiceStatus status,
                                 List<QueryableTopic> topics, String endpointUrl,
                                 List<McpPersonalAuthorization.ConnectionInfo> connections) {}

    private final McpServiceDAO services;
    private final McpActiveSnapshotCache snapshots;
    private final PermissionService permissions;
    private final SubjectDAO subjects;
    private final DataSourceDAO dataSources;
    private final ResourceAclDAO acl;
    private final UserGroupService groups;
    private final McpPersonalAuthorization authorization;

    public McpPersonalAccessService(McpServiceDAO services, McpActiveSnapshotCache snapshots,
                                    PermissionService permissions, SubjectDAO subjects, DataSourceDAO dataSources,
                                    ResourceAclDAO acl, UserGroupService groups, McpPersonalAuthorization authorization) {
        this.services = services;
        this.snapshots = snapshots;
        this.permissions = permissions;
        this.subjects = subjects;
        this.dataSources = dataSources;
        this.acl = acl;
        this.groups = groups;
        this.authorization = authorization;
    }

    @Transactional(readOnly = true)
    public PersonalAccess get(String serviceId) {
        User user = RequestContext.getUser();
        var service = services.findById(serviceId)
                .filter(row -> row.getStatus() == McpServiceStatus.PUBLISHED)
                .orElseThrow(() -> new DatiException(ErrorCode.MS_SERVICE_NOT_FOUND, serviceId));
        permissions.requireMcpService(service, Permission.VIEW);
        var snapshot = snapshots.get(serviceId, service.getActiveVersionId());
        if (snapshot == null) {
            throw new DatiException(ErrorCode.MS_SERVICE_NOT_FOUND, serviceId);
        }
        Set<String> published = SnapshotCacheScope.subjects(snapshot);
        Map<String, Set<GrantSource>> grants = topicGrants(user, published);
        List<SubjectPO> queryable = subjects.findAllById(grants.keySet());
        if (queryable.isEmpty()) {
            throw new DatiException(ErrorCode.PERMISSION_DENIED);
        }
        Map<String, String> sourceNames = dataSources.findAllById(queryable.stream()
                        .map(SubjectPO::getDatasourceId).collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(DataSourcePO::getId, DataSourcePO::getName));
        List<QueryableTopic> topics = queryable.stream()
                .map(subject -> new QueryableTopic(subject.getId(), subject.getName(),
                        sourceNames.get(subject.getDatasourceId()), grants.get(subject.getId())))
                .sorted(Comparator.comparing(QueryableTopic::name).thenComparing(QueryableTopic::id))
                .toList();
        String endpoint = authorization.publicOrigin()
                .map(origin -> origin + "/personal/" + service.getCode() + "/mcp").orElse(null);
        return new PersonalAccess(serviceId, service.getName(), service.getCode(), service.getStatus(),
                topics, endpoint, authorization.connections(user.getId(), serviceId));
    }

    public void revoke(String serviceId, String connectionId) {
        if (!authorization.revoke(RequestContext.getUser().getId(), serviceId, connectionId)) {
            throw new DatiException(ErrorCode.NOT_FOUND);
        }
    }

    private Map<String, Set<GrantSource>> topicGrants(User user, Set<String> published) {
        Map<String, Set<GrantSource>> grants = new HashMap<>();
        if (user.isAdmin()) {
            published.forEach(id -> grants.put(id, EnumSet.of(GrantSource.ADMIN)));
            return grants;
        }
        acl.findByResourceTypeAndPrincipalTypeAndPrincipalIdOrderByCreatedAtDesc(
                ResourceType.SUBJECT, PrincipalType.USER, user.getId())
                .forEach(row -> addGrant(grants, published, row, GrantSource.USER));
        acl.findByResourceTypeAndPrincipalTypeAndPrincipalIdIn(
                ResourceType.SUBJECT, PrincipalType.GROUP, groups.groupIdsOf(user.getId()))
                .forEach(row -> addGrant(grants, published, row,
                        PrincipalType.ALL_USERS.equals(row.getPrincipalId()) ? GrantSource.ALL_USERS : GrantSource.GROUP));
        return grants;
    }

    private static void addGrant(Map<String, Set<GrantSource>> grants, Set<String> published,
                                 ResourceAclPO row, GrantSource source) {
        if (published.contains(row.getResourceId()) && row.getPermission().covers(Permission.VIEW)) {
            grants.computeIfAbsent(row.getResourceId(), id -> EnumSet.noneOf(GrantSource.class)).add(source);
        }
    }
}
