package com.dati.mcp.domain.service;

import com.dati.auth.authentication.User;
import com.dati.auth.domain.model.UserStatus;
import com.dati.auth.repository.dao.UserRepository;
import com.dati.auth.repository.mapper.UserMapper;
import com.dati.auth.repository.po.UserPO;
import com.dati.mcp.repository.dao.McpPersonalAuthorizationDAO;
import com.dati.mcp.server.oauth.McpPersonalClients;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.stereotype.Service;

import java.security.Principal;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

@Service
public class McpPersonalAuthorization {
    public record ConnectionInfo(String id, String clientName, Instant createdAt) {
    }

    private final McpPersonalAuthorizationDAO authorizations;
    private final McpPersonalClients clients;
    private final UserRepository users;
    private final McpPersonalOrigin origin;

    public McpPersonalAuthorization(McpPersonalAuthorizationDAO authorizations, McpPersonalClients clients,
                                    UserRepository users, McpPersonalOrigin origin) {
        this.authorizations = authorizations;
        this.clients = clients;
        this.users = users;
        this.origin = origin;
    }

    public Optional<User> authenticate(String accessToken, String serviceId) {
        if (publicOrigin().isEmpty() || accessToken == null || accessToken.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(authorizations.findByToken(accessToken, OAuth2TokenType.ACCESS_TOKEN))
            .filter(grant -> McpPersonalClients.belongsToService(grant.getRegisteredClientId(), serviceId))
            .filter(grant -> grant.getAccessToken().isActive())
            .filter(grant -> clients.published(clients.findById(grant.getRegisteredClientId())).isPresent())
            .flatMap(grant -> currentAccount(users, principal(grant)))
            .map(UserMapper::toUser);
    }

    public Optional<String> publicOrigin() {
        return origin.publicOrigin();
    }

    public List<ConnectionInfo> connections(String userId, String serviceId) {
        return authorizations.connections(userId, serviceId).stream()
            .filter(grant -> grant.getAccessToken().isActive())
            .filter(grant -> currentAccount(users, principal(grant)).isPresent())
            .map(grant -> new ConnectionInfo(grant.getId(), clients.findById(grant.getRegisteredClientId()).getClientName(),
                grant.getAccessToken().getToken().getIssuedAt()))
            .toList();
    }

    public boolean revoke(String userId, String serviceId, String id) {
        return authorizations.revoke(userId, serviceId, id);
    }

    public static Authentication principal(OAuth2Authorization grant) {
        return grant.getAttribute(Principal.class.getName());
    }

    public static Optional<UserPO> currentAccount(UserRepository users, Authentication principal) {
        if (principal == null || !(principal.getDetails() instanceof Integer credentialVersion)) {
            return Optional.empty();
        }
        return users.findById(principal.getName())
            .filter(account -> account.getStatus() == UserStatus.ACTIVE)
            .filter(account -> !Boolean.TRUE.equals(account.getMustChangePassword()))
            .filter(account -> Objects.equals(account.getCredentialVersion(), credentialVersion));
    }
}
