package com.dati.auth.domain.service;

import com.dati.auth.authentication.User;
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

@Slf4j
@Component
public class JwtTokenHelper {

    private static final Set<String> PUBLISHED_EXAMPLE_SECRETS = Set.of(
            "this-is-a-32-char-long-default-secret-key",
            "your_jwt_secret_here_min_32_chars_long",
            "dev-secret-key-for-local-demo-seed-0123456789");

    private final SecretKey secretKey;
    private final long expirationSeconds;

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

    public String generateToken(User user) {
        Instant now = Instant.now();
        Instant expiration = now.plusSeconds(expirationSeconds);

        return Jwts.builder()
                .subject(user.getId())
                .claim("name", user.getName())
                .claim("display_name", user.getDisplayName())
                .issuedAt(Date.from(now))
                .expiration(Date.from(expiration))
                .signWith(secretKey)
                .compact();
    }

    public User validateToken(String token) {
        try {
            Claims claims = Jwts.parser()
                    .verifyWith(secretKey)
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();

            String subject = claims.getSubject();
            String name = claims.get("name", String.class);
            if (claims.getExpiration() == null
                    || subject == null || subject.isBlank()
                    || name == null || name.isBlank()) {
                throw new JwtException("Token is missing required claims");
            }
            Date issuedAt = claims.getIssuedAt();
            if (issuedAt != null && issuedAt.after(new Date(System.currentTimeMillis() + 60_000))) {
                throw new JwtException("Token was issued in the future");
            }

            User user = new User();
            user.setId(subject);
            user.setName(name);
            user.setDisplayName(claims.get("display_name", String.class));
            return user;
        } catch (JwtException | IllegalArgumentException e) {
            log.debug("Invalid JWT token: {}", e.getMessage());
            return null;
        }
    }

}
