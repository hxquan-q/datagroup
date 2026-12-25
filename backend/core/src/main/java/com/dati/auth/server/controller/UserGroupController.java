package com.dati.auth.server.controller;

import com.dati.auth.domain.service.UserGroupAdminService;
import com.dati.auth.server.pojo.AddUserGroupMembersRequest;
import com.dati.auth.server.pojo.CreateUserGroupRequest;
import com.dati.auth.server.pojo.UpdateUserGroupRequest;
import com.dati.auth.server.pojo.UserBriefVO;
import com.dati.auth.server.pojo.UserGroupVO;
import com.dati.base.pojo.IdResponse;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/v1/user-groups")
public class UserGroupController {

    private final UserGroupAdminService userGroupAdminService;

    public UserGroupController(UserGroupAdminService userGroupAdminService) {
        this.userGroupAdminService = userGroupAdminService;
    }

    @GetMapping
    public List<UserGroupVO> list(@RequestParam(name = "keyword", required = false) String keyword) {
        return userGroupAdminService.listGroups(keyword);
    }

    @PostMapping
    public IdResponse create(@Valid @RequestBody CreateUserGroupRequest request) {
        return new IdResponse(userGroupAdminService.createGroup(request.getName(), request.getDescription()));
    }

    @PutMapping("/{id}")
    public IdResponse update(@PathVariable String id, @Valid @RequestBody UpdateUserGroupRequest request) {
        userGroupAdminService.updateGroup(id, request.getName(), request.getDescription());
        return new IdResponse(id);
    }

    @DeleteMapping("/{id}")
    public IdResponse delete(@PathVariable String id) {
        userGroupAdminService.deleteGroup(id);
        return new IdResponse(id);
    }

    @GetMapping("/{id}/members")
    public List<UserBriefVO> listMembers(@PathVariable String id) {
        return userGroupAdminService.listMembers(id);
    }

    @PostMapping("/{id}/members")
    public IdResponse addMembers(@PathVariable String id, @Valid @RequestBody AddUserGroupMembersRequest request) {
        userGroupAdminService.addMembers(id, request.getUserIds());
        return new IdResponse(id);
    }

    @DeleteMapping("/{id}/members/{userId}")
    public IdResponse removeMember(@PathVariable String id, @PathVariable String userId) {
        userGroupAdminService.removeMember(id, userId);
        return new IdResponse(id);
    }
}
