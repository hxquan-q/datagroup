package com.dati.auth.server.controller;

import com.dati.auth.authentication.LoginContext;
import com.dati.auth.authentication.User;
import com.dati.auth.domain.service.AuthenticationService;
import com.dati.auth.server.pojo.LoginRequest;
import com.dati.auth.server.pojo.LoginResponse;
import com.dati.base.ClientAddressResolver;
import com.dati.base.RequestContext;
import com.dati.config.Interceptor.OpenToUsers;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1/auth")
@Tag(name = "auth-controller")
public class AuthController {

    private final AuthenticationService authenticationService;
    private final ClientAddressResolver clientAddressResolver;

    public AuthController(AuthenticationService authenticationService,
                          ClientAddressResolver clientAddressResolver) {
        this.authenticationService = authenticationService;
        this.clientAddressResolver = clientAddressResolver;
    }

    @PostMapping("/login")
    public LoginResponse login(@Valid @RequestBody LoginRequest request, HttpServletRequest httpRequest) {
        ClientAddressResolver.ClientAddress address = clientAddressResolver.resolve(httpRequest);
        LoginContext context = new LoginContext(address.clientIp(), address.peerIp(),
                httpRequest.getHeader(HttpHeaders.USER_AGENT));
        String token = authenticationService.login(request, context);
        return new LoginResponse(token);
    }

    @OpenToUsers(whilePasswordChangeRequired = true)
    @GetMapping("/me")
    public User me() {
        return RequestContext.getUser();
    }

}
