package com.dati.mcp.repository.dao;

import com.dati.mcp.server.oauth.McpPersonalClients.Desktop;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames;
import org.springframework.security.oauth2.server.authorization.JdbcOAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

@Repository
public class McpPersonalAuthorizationDAO extends JdbcOAuth2AuthorizationService {
    public static final OAuth2TokenType CODE = new OAuth2TokenType(OAuth2ParameterNames.CODE);

    private final JdbcOperations jdbc;

    public McpPersonalAuthorizationDAO(JdbcOperations jdbc, RegisteredClientRepository clients) {
        super(jdbc, clients);
        this.jdbc = jdbc;
    }

    @Override
    public OAuth2Authorization findByToken(String token, OAuth2TokenType tokenType) {
        OAuth2Authorization authorization = super.findByToken(token, tokenType);
        return authorization != null && authorization.getToken(token) != null ? authorization : null;
    }

    public List<OAuth2Authorization> connections(String userId, String serviceId) {
        return jdbc.query("""
            SELECT * FROM oauth2_authorization
            WHERE principal_name = ? AND registered_client_id IN (?, ?) AND access_token_expires_at > ?
            ORDER BY access_token_issued_at DESC, id
            """, getAuthorizationRowMapper(), userId,
            Desktop.CODEX.registrationId(serviceId), Desktop.CURSOR.registrationId(serviceId),
            Timestamp.from(Instant.now()));
    }

    public boolean revoke(String userId, String serviceId, String id) {
        return jdbc.update("""
            DELETE FROM oauth2_authorization
            WHERE id = ? AND principal_name = ? AND registered_client_id IN (?, ?)
              AND access_token_value IS NOT NULL
            """, id, userId, Desktop.CODEX.registrationId(serviceId), Desktop.CURSOR.registrationId(serviceId)) > 0;
    }

    public boolean lockCode(String code) {
        return !jdbc.queryForList("""
            SELECT id FROM oauth2_authorization WHERE authorization_code_value = ? FOR UPDATE
            """, String.class, code).isEmpty();
    }

    public void lockAccessToken(String token) {
        jdbc.queryForList("""
            SELECT id FROM oauth2_authorization WHERE access_token_value = ? FOR UPDATE
            """, String.class, token);
    }
}
