package com.dati.auth.server.controller;

import com.dati.auth.domain.service.UserAccountService;
import com.dati.auth.server.pojo.ChangePasswordRequest;
import com.dati.auth.server.pojo.LoginResponse;
import com.dati.config.Interceptor.OpenToUsers;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Self-service password change for the authenticated user; returns a new login token. */
@RestController
@RequestMapping("/v1/auth")
public class PasswordController {

    private final UserAccountService userAccountService;

    public PasswordController(UserAccountService userAccountService) {
        this.userAccountService = userAccountService;
    }

    @OpenToUsers(whilePasswordChangeRequired = true)
    @PutMapping("/password")
    public LoginResponse changePassword(@Valid @RequestBody ChangePasswordRequest request) {
        return new LoginResponse(userAccountService.changeOwnPassword(
                request.getCurrentPassword(), request.getNewPassword()));
    }
}
