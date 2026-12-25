package com.dati.auth.server.controller;

import com.dati.auth.domain.service.UserService;
import com.dati.auth.server.pojo.UserBriefVO;
import com.dati.permission.domain.service.PermissionService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/v1/users")
public class UserController {

    private final UserService userService;
    private final PermissionService permissionService;

    public UserController(UserService userService, PermissionService permissionService) {
        this.userService = userService;
        this.permissionService = permissionService;
    }

    /** Admin-only account search returning active accounts with minimal fields. */
    @GetMapping("/search")
    public List<UserBriefVO> search(@RequestParam(name = "keyword", required = false) String keyword) {
        permissionService.requireAdmin();
        return userService.searchUsers(keyword == null ? "" : keyword.trim());
    }
}
