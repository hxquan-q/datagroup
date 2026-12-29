package com.dati.mcp.server.oauth;

import com.dati.auth.authentication.LoginContext;
import com.dati.auth.domain.model.LoginName;
import com.dati.auth.domain.service.AuthenticationService;
import com.dati.auth.repository.dao.UserRepository;
import com.dati.auth.repository.po.UserPO;
import com.dati.auth.server.pojo.LoginRequest;
import com.dati.base.ClientAddressResolver;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.mcp.domain.service.McpPersonalAuthorization;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.ProviderNotFoundException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;

import java.util.List;

final class McpPersonalLocalLogin implements AuthenticationManager {
    private final AuthenticationService authentication;
    private final UserRepository users;
    private final ClientAddressResolver addresses;

    McpPersonalLocalLogin(AuthenticationService authentication, UserRepository users, ClientAddressResolver addresses) {
        this.authentication = authentication;
        this.users = users;
        this.addresses = addresses;
    }

    @Override
    public Authentication authenticate(Authentication requestAuthentication) {
        if (!(requestAuthentication instanceof UsernamePasswordAuthenticationToken)
                || !(requestAuthentication.getDetails() instanceof HttpServletRequest request)) {
            throw new ProviderNotFoundException("Unsupported authentication type");
        }
        McpPersonalOAuthLoginFlow.verifyForm(request);
        String username = requestAuthentication.getName();
        if (username.isBlank() || username.length() > 64) {
            throw invalidCredentials();
        }

        UserPO before = users.findByName(LoginName.normalize(username)).orElse(null);
        var address = addresses.resolve(request);
        String token;
        try {
            token = authentication.login(new LoginRequest("local", username, (String) requestAuthentication.getCredentials()),
                new LoginContext(address.clientIp(), address.peerIp(), request.getHeader(HttpHeaders.USER_AGENT)));
        } catch (DatiException e) {
            if (e.getCode() != ErrorCode.AUTH_LOGIN_FAILED && e.getCode() != ErrorCode.AUTH_TYPE_UNSUPPORTED) {
                throw e;
            }
            throw invalidCredentials();
        }

        var user = authentication.authenticate(new HttpServletRequestWrapper(request) {
            @Override
            public String getHeader(String name) {
                return HttpHeaders.AUTHORIZATION.equalsIgnoreCase(name) ? "Bearer " + token : super.getHeader(name);
            }
        }).orElseThrow(McpPersonalLocalLogin::invalidCredentials);
        if (before == null || !before.getId().equals(user.getId()) || user.isPasswordChangeRequired()) {
            throw invalidCredentials();
        }

        var authenticated = UsernamePasswordAuthenticationToken.authenticated(user.getId(), null, List.of());
        authenticated.setDetails(before.getCredentialVersion());
        McpPersonalAuthorization.currentAccount(users, authenticated).orElseThrow(McpPersonalLocalLogin::invalidCredentials);
        return authenticated;
    }

    private static BadCredentialsException invalidCredentials() {
        return new BadCredentialsException("Invalid account credentials");
    }
}
