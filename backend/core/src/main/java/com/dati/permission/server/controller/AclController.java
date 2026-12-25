package com.dati.permission.server.controller;

import com.dati.base.pojo.IdResponse;
import com.dati.permission.domain.model.PrincipalType;
import com.dati.permission.domain.model.ResourceAcl;
import com.dati.permission.domain.model.ResourceType;
import com.dati.permission.domain.service.AclService;
import com.dati.permission.domain.service.PermissionService;
import com.dati.permission.server.pojo.AclEntryVO;
import com.dati.permission.server.pojo.GrantRequest;
import com.dati.permission.server.pojo.PrincipalAclVO;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/v1/acls")
public class AclController {

    private final AclService aclService;
    private final PermissionService permissionService;

    public AclController(AclService aclService, PermissionService permissionService) {
        this.aclService = aclService;
        this.permissionService = permissionService;
    }

    @PostMapping("/{type}/{resourceId}")
    public IdResponse grant(@PathVariable ResourceType type,
                            @PathVariable String resourceId,
                            @Valid @RequestBody GrantRequest request) {
        permissionService.requireAdmin();
        String id = aclService.grant(type, resourceId, request.getPrincipalType(), request.getPrincipalId());
        return new IdResponse(id);
    }

    @DeleteMapping("/{type}/{resourceId}/{principalType}/{principalId}")
    public IdResponse revoke(@PathVariable ResourceType type,
                             @PathVariable String resourceId,
                             @PathVariable PrincipalType principalType,
                             @PathVariable String principalId) {
        permissionService.requireAdmin();
        aclService.revoke(type, resourceId, principalType, principalId);
        return new IdResponse(resourceId);
    }

    @GetMapping("/{type}/{resourceId}")
    public List<AclEntryVO> list(@PathVariable ResourceType type,
                                 @PathVariable String resourceId) {
        permissionService.requireAdmin();
        return aclService.list(type, resourceId).stream().map(this::toVO).toList();
    }

    @GetMapping
    public List<PrincipalAclVO> listByPrincipal(
            @RequestParam(name = "principal_type") PrincipalType principalType,
            @RequestParam(name = "principal_id") String principalId) {
        permissionService.requireAdmin();
        return aclService.listByPrincipal(principalType, principalId).stream()
                .map(this::toPrincipalVO)
                .toList();
    }

    private AclEntryVO toVO(ResourceAcl acl) {
        AclEntryVO vo = new AclEntryVO();
        vo.setId(acl.getId());
        vo.setPrincipalType(acl.getPrincipalType().name());
        vo.setPrincipalId(acl.getPrincipalId());
        vo.setPrincipalName(acl.getPrincipalName());
        vo.setLoginName(acl.getLoginName());
        vo.setMemberCount(acl.getMemberCount());
        vo.setPermission(acl.getPermission().name());
        vo.setCreatedBy(acl.getCreatedBy());
        vo.setCreatedByName(acl.getCreatedByName());
        vo.setCreatedAt(acl.getCreatedAt());
        return vo;
    }

    private PrincipalAclVO toPrincipalVO(ResourceAcl acl) {
        PrincipalAclVO vo = new PrincipalAclVO();
        vo.setId(acl.getId());
        vo.setResourceId(acl.getResourceId());
        vo.setResourceName(acl.getResourceName());
        vo.setPermission(acl.getPermission().name());
        vo.setCreatedBy(acl.getCreatedBy());
        vo.setCreatedByName(acl.getCreatedByName());
        vo.setCreatedAt(acl.getCreatedAt());
        return vo;
    }
}
