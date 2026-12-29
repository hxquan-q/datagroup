package com.dati.auth.server.controller;

import com.dati.auth.domain.model.UserRole;
import com.dati.auth.domain.model.UserStatus;
import com.dati.auth.domain.service.UserAccountService;
import com.dati.auth.server.pojo.CreateUserRequest;
import com.dati.auth.server.pojo.ResetPasswordRequest;
import com.dati.auth.server.pojo.UpdateUserRequest;
import com.dati.auth.server.pojo.UpdateUserStatusRequest;
import com.dati.auth.server.pojo.UserAccountVO;
import com.dati.auth.server.pojo.UserDepartmentCountVO;
import com.dati.base.pojo.IdResponse;
import com.dati.base.pojo.PageReq;
import com.dati.base.pojo.PageResponse;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Admin-only account administration; self-registration and account deletion do not exist. */
@RestController
@RequestMapping("/v1/users")
public class UserAdminController {

    private final UserAccountService userAccountService;

    public UserAdminController(UserAccountService userAccountService) {
        this.userAccountService = userAccountService;
    }

    @GetMapping
    public PageResponse<UserAccountVO> list(
            @Valid PageReq pageReq,
            @RequestParam(name = "keyword", required = false) String keyword,
            @RequestParam(name = "role", required = false) UserRole role,
            @RequestParam(name = "status", required = false) UserStatus status,
            @RequestParam(name = "group_id", required = false) String groupId,
            @RequestParam(name = "org", required = false) String org,
            @RequestParam(name = "dept", required = false) String dept,
            @RequestParam(name = "unassigned_org", defaultValue = "false") boolean unassignedOrg,
            @RequestParam(name = "unassigned_dept", defaultValue = "false") boolean unassignedDept) {
        return userAccountService.listUsers(pageReq, keyword, role, status, groupId, org, dept,
                unassignedOrg, unassignedDept);
    }

    @GetMapping("/department-tree")
    public List<UserDepartmentCountVO> departmentTree() {
        return userAccountService.departmentTree();
    }

    @PostMapping
    public IdResponse create(@Valid @RequestBody CreateUserRequest request) {
        return new IdResponse(userAccountService.createUser(request));
    }

    @PutMapping("/{id}")
    public IdResponse update(@PathVariable String id, @Valid @RequestBody UpdateUserRequest request) {
        userAccountService.updateUser(id, request);
        return new IdResponse(id);
    }

    @PutMapping("/{id}/status")
    public IdResponse changeStatus(@PathVariable String id,
                                   @Valid @RequestBody UpdateUserStatusRequest request) {
        userAccountService.changeStatus(id, request.getStatus());
        return new IdResponse(id);
    }

    @PutMapping("/{id}/password")
    public IdResponse resetPassword(@PathVariable String id,
                                    @Valid @RequestBody ResetPasswordRequest request) {
        userAccountService.resetPassword(id, request.getPassword());
        return new IdResponse(id);
    }
}
