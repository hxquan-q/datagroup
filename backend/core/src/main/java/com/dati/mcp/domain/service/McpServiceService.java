package com.dati.mcp.domain.service;

import com.dati.auth.authentication.User;
import com.dati.auth.domain.service.UserGroupService;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.base.pojo.BasePO;
import com.dati.common.StringUtils;
import com.dati.mcp.domain.model.McpService;
import com.dati.mcp.domain.model.McpServiceDataScope;
import com.dati.mcp.domain.model.McpServiceStatus;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.repository.dao.McpCustomToolDAO;
import com.dati.mcp.repository.dao.McpPrebuiltToolConfigDAO;
import com.dati.mcp.repository.dao.McpPromptDAO;
import com.dati.mcp.repository.dao.McpServiceDAO;
import com.dati.mcp.repository.dao.McpServiceDataScopeDAO;
import com.dati.mcp.repository.dao.McpServiceSnapshotDAO;
import com.dati.mcp.repository.mapper.McpServiceDataScopeMapper;
import com.dati.mcp.repository.mapper.McpServiceMapper;
import com.dati.mcp.repository.po.McpPrebuiltToolConfigPO;
import com.dati.mcp.repository.po.McpServiceDataScopePO;
import com.dati.mcp.repository.po.McpServicePO;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.model.ResourceType;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.repository.dao.SubjectDAO;
import com.dati.semantic.repository.po.SubjectPO;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Service
public class McpServiceService {

    private static final Pattern CODE_PATTERN = Pattern.compile("^[a-z0-9]([a-z0-9_-]{0,62}[a-z0-9])?$");
    private static final Set<McpToolType> AGENT_TOOLS = Set.of(
        McpToolType.SEARCH_SEMANTICS, McpToolType.INSPECT_METRIC, McpToolType.QUERY_METRIC,
        McpToolType.REPORT_QUERY_SESSION);

    private final McpServiceDAO mcpServiceDAO;
    private final McpServiceDataScopeDAO dataScopeDAO;
    private final McpServiceSnapshotDAO snapshotDAO;
    private final McpPrebuiltToolConfigDAO prebuiltToolConfigDAO;
    private final McpCustomToolDAO customToolDAO;
    private final McpPromptDAO promptDAO;
    private final PermissionService permissionService;
    private final McpServiceDataScopeService dataScopeService;
    private final UserGroupService userGroupService;
    private final SubjectDAO subjectDAO;
    private final McpActiveSnapshotCache snapshotCache;

    public McpServiceService(McpServiceDAO mcpServiceDAO,
                             McpServiceDataScopeDAO dataScopeDAO,
                             McpServiceSnapshotDAO snapshotDAO,
                             McpPrebuiltToolConfigDAO prebuiltToolConfigDAO,
                             McpCustomToolDAO customToolDAO,
                             McpPromptDAO promptDAO,
                             PermissionService permissionService,
                             McpServiceDataScopeService dataScopeService,
                             UserGroupService userGroupService,
                             SubjectDAO subjectDAO,
                             McpActiveSnapshotCache snapshotCache) {
        this.mcpServiceDAO = mcpServiceDAO;
        this.dataScopeDAO = dataScopeDAO;
        this.snapshotDAO = snapshotDAO;
        this.prebuiltToolConfigDAO = prebuiltToolConfigDAO;
        this.customToolDAO = customToolDAO;
        this.promptDAO = promptDAO;
        this.permissionService = permissionService;
        this.dataScopeService = dataScopeService;
        this.userGroupService = userGroupService;
        this.subjectDAO = subjectDAO;
        this.snapshotCache = snapshotCache;
    }

    @Transactional
    public String createMcpService(McpService service, List<McpServiceDataScope> scopes) {
        permissionService.requireAdmin();
        validateNewService(service, scopes);
        service.setStatus(McpServiceStatus.DRAFT);
        McpServicePO po = McpServiceMapper.toPO(service);
        McpAccessKey.issue(po, service.getCreatedBy());
        po = mcpServiceDAO.save(po);
        final String serviceId = po.getId();
        final String currentUserId = RequestContext.currentUserId();
        final String actor = currentUserId != null ? currentUserId : service.getCreatedBy();
        List<McpServiceDataScopePO> scopePos = scopes.stream().map(scope -> {
            scope.setServiceId(serviceId);
            McpServiceDataScopePO scopePO = McpServiceDataScopeMapper.toPO(scope);
            if (actor != null) {
                scopePO.setCreatedBy(actor);
                scopePO.setUpdatedBy(actor);
            }
            return scopePO;
        }).toList();
        dataScopeDAO.saveAll(scopePos);
        prebuiltToolConfigDAO.saveAll(Arrays.stream(McpToolType.values())
            .filter(McpToolType::isPrebuilt)
            .map(type -> {
                var config = new McpPrebuiltToolConfigPO();
                config.setServiceId(serviceId);
                config.setToolType(type);
                config.setEnabled(AGENT_TOOLS.contains(type));
                if (actor != null) {
                    config.setCreatedBy(actor);
                    config.setUpdatedBy(actor);
                }
                return config;
            }).toList());
        return po.getId();
    }

    /** Runs every check of {@link #createMcpService} without writing anything; normalizes the scopes in place. */
    public void validateNewService(McpService service, List<McpServiceDataScope> scopes) {
        permissionService.requireAdmin();
        String code = service.getCode();
        if (code == null || code.isBlank()) {
            throw new DatiException(ErrorCode.MS_SERVICE_CODE_REQUIRED);
        }
        if (!CODE_PATTERN.matcher(code).matches()) {
            throw new DatiException(ErrorCode.MS_SERVICE_CODE_INVALID);
        }
        if (mcpServiceDAO.existsByCode(code)) {
            throw new DatiException(ErrorCode.MS_SERVICE_CODE_EXISTS, code);
        }
        validateScopes(scopes);
    }

    /**
     * Checks the scopes a service is created or re-scoped with and normalizes them in place: there is at least one,
     * and each data source or subject it references exists.
     */
    public void validateScopes(List<McpServiceDataScope> scopes) {
        if (scopes == null || scopes.isEmpty()) {
            throw new DatiException(ErrorCode.MS_SERVICE_DATA_SCOPE_REQUIRED);
        }
        dataScopeService.validateScopePermission(scopes);
        dataScopeService.normalizeAndValidateScopes(scopes);
    }

    @Transactional
    public void updateMcpService(String id, McpService service) {
        McpServicePO po = mcpServiceDAO.findById(id)
                .orElseThrow(() -> new DatiException(ErrorCode.MS_SERVICE_NOT_FOUND, id));
        permissionService.requireMcpService(po, Permission.EDIT);
        if (service.getName() != null) {
            po.setName(service.getName());
        }
        if (service.getDescription() != null) {
            po.setDescription(service.getDescription());
        }
        if (service.getUpdatedBy() != null) {
            po.setUpdatedBy(service.getUpdatedBy());
        }
    }

    public McpService getMcpService(String id) {
        McpServicePO po = mcpServiceDAO.findById(id)
                .orElseThrow(() -> new DatiException(ErrorCode.MS_SERVICE_NOT_FOUND, id));
        permissionService.requireMcpService(po, Permission.VIEW);
        return McpServiceMapper.toModel(po);
    }

    /**
     * An explicit subject selects published snapshots containing that readable subject. Otherwise administrators
     * see all matching services and other users see publications with at least one readable subject.
     */
    public Page<McpService> listMcpServices(String keyword, McpServiceStatus status, String subjectId, Pageable pageable) {
        User user = RequestContext.getUser();
        Set<String> readableSubjectIds;
        if (subjectId != null) {
            permissionService.requireSubject(subjectId, Permission.VIEW);
            if (status != null && status != McpServiceStatus.PUBLISHED) return Page.empty(pageable);
            readableSubjectIds = Set.of(subjectId);
        } else if (permissionService.isAdmin(user)) {
            return listMcpServicesUnfiltered(keyword, status, pageable);
        } else {
            readableSubjectIds = subjectDAO.findAllAccessible(user.getId(),
                            userGroupService.groupIdsOf(user.getId()), Pageable.unpaged())
                    .getContent().stream()
                    .map(SubjectPO::getId)
                    .collect(Collectors.toSet());
        }
        List<McpService> visible = publishedServices(readableSubjectIds, keyword, pageable.getSort());
        long offset = pageable.getOffset();
        int from = offset >= visible.size() ? visible.size() : (int) offset;
        int to = Math.min(from + pageable.getPageSize(), visible.size());
        return new PageImpl<>(visible.subList(from, to), pageable, visible.size());
    }

    private Page<McpService> listMcpServicesUnfiltered(String keyword, McpServiceStatus status, Pageable pageable) {
        if (StringUtils.isEmpty(keyword) && status == null) {
            return mcpServiceDAO.findAll(pageable).map(McpServiceMapper::toModel);
        }
        if (StringUtils.isEmpty(keyword)) {
            return mcpServiceDAO.findAllByStatus(status, pageable).map(McpServiceMapper::toModel);
        }
        if (status == null) {
            return mcpServiceDAO.findAllByNameContainingOrId(keyword, pageable)
                    .map(McpServiceMapper::toModel);
        }
        return mcpServiceDAO.searchByKeywordAndStatus(keyword, status, pageable)
                .map(McpServiceMapper::toModel);
    }

    /** Published services whose active snapshot contains the subject, newest first. */
    public List<McpService> listPublishedServicesBySubject(String subjectId) {
        if (!subjectDAO.existsById(subjectId)) {
            throw new DatiException(ErrorCode.SM_SUBJECT_NOT_FOUND, subjectId);
        }
        Sort newestFirst = Sort.by(Sort.Direction.DESC, BasePO.Fields.createdAt);
        return publishedServices(Set.of(subjectId), null, newestFirst);
    }

    private List<McpService> publishedServices(Set<String> subjects, String keyword, Sort sort) {
        if (subjects.isEmpty()) return List.of();
        return mcpServiceDAO.findAllByStatus(McpServiceStatus.PUBLISHED, Pageable.unpaged(sort))
                .getContent().stream()
                .filter(po -> !Collections.disjoint(activeSnapshotSubjects(po), subjects))
                .map(McpServiceMapper::toModel)
                .filter(service -> matchesKeyword(service, keyword))
                .toList();
    }

    private Set<String> activeSnapshotSubjects(McpServicePO po) {
        var content = snapshotCache.get(po.getId(), po.getActiveVersionId());
        return content == null ? Set.of() : SnapshotCacheScope.subjects(content);
    }

    private static boolean matchesKeyword(McpService service, String keyword) {
        if (StringUtils.isEmpty(keyword)) {
            return true;
        }
        String lower = keyword.toLowerCase(Locale.ROOT);
        return service.getId().equals(keyword)
                || (service.getName() != null && service.getName().toLowerCase(Locale.ROOT).contains(lower))
                || (service.getCode() != null && service.getCode().toLowerCase(Locale.ROOT).contains(lower));
    }

    /**
     * 级联删除服务及其全部子数据（快照/数据范围/预置工具/自定义工具/Prompt）。
     * 已发布服务同样允许直接删除，无需先停用。
     */
    @Transactional
    public void deleteMcpService(String serviceId) {
        McpServicePO po = mcpServiceDAO.findById(serviceId)
                .orElseThrow(() -> new DatiException(ErrorCode.MS_SERVICE_NOT_FOUND, serviceId));
        permissionService.requireMcpService(po, Permission.EDIT);
        snapshotDAO.deleteAllByServiceId(serviceId);
        dataScopeDAO.deleteAllByServiceId(serviceId);
        prebuiltToolConfigDAO.deleteAllByServiceId(serviceId);
        customToolDAO.deleteAllByServiceId(serviceId);
        promptDAO.deleteAllByServiceId(serviceId);
        mcpServiceDAO.deleteById(serviceId);
        permissionService.onResourceDeleted(ResourceType.MCP_SERVICE, serviceId);
    }

}
