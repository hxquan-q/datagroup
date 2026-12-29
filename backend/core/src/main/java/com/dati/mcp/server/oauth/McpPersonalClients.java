package com.dati.mcp.server.oauth;

import com.dati.mcp.domain.model.McpServiceStatus;
import com.dati.mcp.repository.dao.McpServiceDAO;
import com.dati.mcp.repository.po.McpServicePO;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.settings.ClientSettings;
import org.springframework.security.oauth2.server.authorization.settings.OAuth2TokenFormat;
import org.springframework.security.oauth2.server.authorization.settings.TokenSettings;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Optional;

@Component
public class McpPersonalClients implements RegisteredClientRepository {
    public static final String SCOPE = "mcp";

    public enum Desktop {
        CODEX("codex", "Codex", "http://127.0.0.1:43127/callback"),
        CURSOR("cursor", "Cursor", "http://localhost:8787/callback");

        private final String key;
        private final String label;
        private final String callback;

        Desktop(String key, String label, String callback) {
            this.key = key;
            this.label = label;
            this.callback = callback;
        }

        public String registrationId(String serviceId) {
            return key + ":" + serviceId;
        }

        String callback() {
            return callback;
        }

        private String prefix() {
            return "xiaoai-" + key + "-";
        }

        private RegisteredClient registeredClient(String serviceId, String code) {
            return RegisteredClient.withId(registrationId(serviceId))
                .clientId(prefix() + code)
                .clientName(label)
                .clientAuthenticationMethod(ClientAuthenticationMethod.NONE)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri(callback)
                .scope(SCOPE)
                .clientSettings(ClientSettings.builder().requireProofKey(true).build())
                .tokenSettings(TokenSettings.builder()
                    .authorizationCodeTimeToLive(Duration.ofMinutes(5))
                    .accessTokenFormat(OAuth2TokenFormat.REFERENCE)
                    .accessTokenTimeToLive(Duration.ofHours(8))
                    .build())
                .build();
        }
    }

    private final McpServiceDAO services;

    public McpPersonalClients(McpServiceDAO services) {
        this.services = services;
    }

    @Override
    public RegisteredClient findByClientId(String clientId) {
        for (Desktop desktop : Desktop.values()) {
            if (clientId.startsWith(desktop.prefix())) {
                String code = clientId.substring(desktop.prefix().length());
                return published(code)
                    .map(service -> desktop.registeredClient(service.getId(), service.getCode()))
                    .orElse(null);
            }
        }
        return null;
    }

    @Override
    public RegisteredClient findById(String id) {
        for (Desktop desktop : Desktop.values()) {
            String prefix = desktop.registrationId("");
            if (id.startsWith(prefix)) {
                String serviceId = id.substring(prefix.length());
                String code = services.findById(serviceId).map(McpServicePO::getCode).orElse(serviceId);
                return desktop.registeredClient(serviceId, code);
            }
        }
        return null;
    }

    @Override
    public void save(RegisteredClient registeredClient) {
        throw new UnsupportedOperationException("Desktop clients are registered by publication");
    }

    public Optional<McpServicePO> published(String code) {
        return services.findByCode(code).filter(service -> code.equals(service.getCode()))
            .filter(service -> service.getStatus() == McpServiceStatus.PUBLISHED && service.getActiveVersionId() != null);
    }

    public Optional<McpServicePO> published(RegisteredClient client) {
        for (Desktop desktop : Desktop.values()) {
            if (client.getClientId().startsWith(desktop.prefix())) {
                return published(client.getClientId().substring(desktop.prefix().length()))
                    .filter(service -> desktop.registrationId(service.getId()).equals(client.getId()));
            }
        }
        return Optional.empty();
    }

    public static boolean belongsToService(String registrationId, String serviceId) {
        return Desktop.CODEX.registrationId(serviceId).equals(registrationId)
            || Desktop.CURSOR.registrationId(serviceId).equals(registrationId);
    }
}
