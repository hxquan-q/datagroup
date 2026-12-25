package com.dati.auth.domain.service;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("JwtTokenHelper tests")
class JwtTokenHelperTest {

    private static final String SECRET = "0123456789abcdefghijklmnopqrstuvwxyz";
    private static final SecretKey KEY = Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8));

    private final JwtTokenHelper helper = new JwtTokenHelper(SECRET, 3600);

    @ParameterizedTest
    @ValueSource(strings = {
        "this-is-a-32-char-long-default-secret-key",
        "your_jwt_secret_here_min_32_chars_long",
        "dev-secret-key-for-local-demo-seed-0123456789"
    })
    @DisplayName("rejects a published example secret")
    void constructor_shouldRejectPublishedSecret(String publishedSecret) {
        assertThatThrownBy(() -> new JwtTokenHelper(publishedSecret, 3600))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("JWT_SECRET");
    }

    @Test
    @DisplayName("round-trips the user id and credential version of a generated token")
    void validateToken_shouldAcceptGeneratedToken() {
        String token = helper.generateToken("user-1", 3);

        JwtTokenHelper.TokenSubject subject = helper.validateToken(token);

        assertThat(subject).isNotNull();
        assertThat(subject.userId()).isEqualTo("user-1");
        assertThat(subject.credentialVersion()).isEqualTo(3);
    }

    @Test
    @DisplayName("rejects a token without an expiration")
    void validateToken_shouldRejectMissingExpiration() {
        String token = Jwts.builder()
                .subject("user-1")
                .claim("ver", 0)
                .issuedAt(Date.from(Instant.now()))
                .signWith(KEY)
                .compact();

        assertThat(helper.validateToken(token)).isNull();
    }

    @Test
    @DisplayName("rejects a token without a subject")
    void validateToken_shouldRejectMissingSubject() {
        String token = Jwts.builder()
                .claim("ver", 0)
                .issuedAt(Date.from(Instant.now()))
                .expiration(Date.from(Instant.now().plusSeconds(3600)))
                .signWith(KEY)
                .compact();

        assertThat(helper.validateToken(token)).isNull();
    }

    @Test
    @DisplayName("rejects a token without a credential version, including tokens issued before the claim existed")
    void validateToken_shouldRejectMissingCredentialVersion() {
        String token = Jwts.builder()
                .subject("user-1")
                .claim("name", "qa-e2e-tester")
                .claim("display_name", "QA")
                .issuedAt(Date.from(Instant.now()))
                .expiration(Date.from(Instant.now().plusSeconds(3600)))
                .signWith(KEY)
                .compact();

        assertThat(helper.validateToken(token)).isNull();
    }

    @Test
    @DisplayName("rejects a token issued in the future")
    void validateToken_shouldRejectFutureIssuedAt() {
        Instant future = Instant.now().plusSeconds(86_400);
        String token = Jwts.builder()
                .subject("user-1")
                .claim("ver", 0)
                .issuedAt(Date.from(future))
                .expiration(Date.from(future.plusSeconds(3600)))
                .signWith(KEY)
                .compact();

        assertThat(helper.validateToken(token)).isNull();
    }

    @Test
    @DisplayName("rejects an expired token")
    void validateToken_shouldRejectExpiredToken() {
        Instant past = Instant.now().minusSeconds(7200);
        String token = Jwts.builder()
                .subject("user-1")
                .claim("ver", 0)
                .issuedAt(Date.from(past))
                .expiration(Date.from(past.plusSeconds(60)))
                .signWith(KEY)
                .compact();

        assertThat(helper.validateToken(token)).isNull();
    }
}
