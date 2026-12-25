package com.dati.permission.server.controller;

import com.dati.permission.domain.service.AclService;
import com.dati.permission.domain.service.PermissionService;
import com.dati.permission.server.pojo.UserSubjectVO;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/v1/users/{userId}/subjects")
public class UserSubjectController {

    private final AclService aclService;
    private final PermissionService permissionService;

    public UserSubjectController(AclService aclService, PermissionService permissionService) {
        this.aclService = aclService;
        this.permissionService = permissionService;
    }

    @GetMapping
    public List<UserSubjectVO> list(@PathVariable String userId) {
        permissionService.requireAdmin();
        return aclService.listUserSubjects(userId);
    }
}
