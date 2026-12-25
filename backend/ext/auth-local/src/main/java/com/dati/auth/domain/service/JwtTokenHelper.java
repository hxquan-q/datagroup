package com.dati.auth.domain.service;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.Set;

/**
 * Issues and parses web login tokens. A token carries only the user id and the credential version it
 * was issued for; the user's current status, role and credential version are read from the database
 * on every request.
 */
@Slf4j
@Component
public class JwtTokenHelper {

    private static final Set<String> PUBLISHED_EXAMPLE_SECRETS = Set.of(
            "this-is-a-32-char-long-default-secret-key",
            "your_jwt_secret_here_min_32_chars_long",
            "dev-secret-key-for-local-demo-seed-0123456789");

    private static final String CREDENTIAL_VERSION_CLAIM = "ver";

    private final SecretKey secretKey;
    private final long expirationSeconds;

    /** The identity and credential version carried by a verified token. */
    public record TokenSubject(String userId, int credentialVersion) {
    }

    public JwtTokenHelper(
            @Value("${auth.jwt.secret}") String secret,
            @Value("${auth.jwt.expiration-seconds:604800}") long expirationSeconds) {
        if (PUBLISHED_EXAMPLE_SECRETS.contains(secret)) {
            throw new IllegalStateException(
                    "JWT_SECRET uses a published example value; set a new random JWT_SECRET.");
        }
        this.secretKey = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        this.expirationSeconds = expirationSeconds;
    }

    public String generateToken(String userId, int credentialVersion) {
        Instant now = Instant.now();
        Instant expiration = now.plusSeconds(expirationSeconds);

        return Jwts.builder()
                .subject(userId)
                .claim(CREDENTIAL_VERSION_CLAIM, credentialVersion)
                .issuedAt(Date.from(now))
                .expiration(Date.from(expiration))
                .signWith(secretKey)
                .compact();
    }

    /**
     * Verifies the signature, expiration and required claims of a token. A token without a user id or
     * credential version claim is rejected.
     */
    public TokenSubject validateToken(String token) {
        try {
            Claims claims = Jwts.parser()
                    .verifyWith(secretKey)
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();

            String subject = claims.getSubject();
            Integer credentialVersion = claims.get(CREDENTIAL_VERSION_CLAIM, Integer.class);
            if (claims.getExpiration() == null
                    || subject == null || subject.isBlank()
                    || credentialVersion == null) {
                throw new JwtException("Token is missing required claims");
            }
            Date issuedAt = claims.getIssuedAt();
            if (issuedAt != null && issuedAt.after(new Date(System.currentTimeMillis() + 60_000))) {
                throw new JwtException("Token was issued in the future");
            }
            return new TokenSubject(subject, credentialVersion);
        } catch (JwtException | IllegalArgumentException e) {
            log.debug("Invalid JWT token: {}", e.getMessage());
            return null;
        }
    }

}
