package com.dati.auth.authentication;

import com.dati.auth.domain.model.LoginResult;
import com.dati.auth.domain.model.UserRole;
import com.dati.auth.domain.model.UserStatus;
import com.dati.auth.domain.service.JwtTokenHelper;
import com.dati.auth.domain.service.LoginAttemptService;
import com.dati.auth.repository.dao.UserRepository;
import com.dati.auth.repository.po.UserPO;
import com.dati.auth.server.pojo.LoginRequest;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@DisplayName("LocalAuthenticationProvider Tests")
class LocalAuthenticationProviderTest {

    private static final LoginContext CONTEXT =
            new LoginContext("203.0.113.10", "10.0.0.2", "QA-Agent/1.0");

    private final UserRepository userRepository = mock(UserRepository.class);
    private final JwtTokenHelper jwtTokenHelper = mock(JwtTokenHelper.class);
    private final LoginAttemptService loginAttempts = mock(LoginAttemptService.class);
    private final BCryptPasswordEncoder passwordEncoder = spy(new BCryptPasswordEncoder(4));
    private final LocalAuthenticationProvider provider =
            new LocalAuthenticationProvider(userRepository, jwtTokenHelper, passwordEncoder, loginAttempts);

    @Test
    @DisplayName("canAuthenticate: should return false when Authorization header is missing")
    void canAuthenticate_missingHeader_shouldReturnFalse() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getHeader("Authorization")).thenReturn(null);

        assertThat(provider.canAuthenticate(request)).isFalse();
    }

    @Test
    @DisplayName("canAuthenticate: should return false when Authorization header is not Bearer")
    void canAuthenticate_nonBearerHeader_shouldReturnFalse() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getHeader("Authorization")).thenReturn("Basic abc123");

        assertThat(provider.canAuthenticate(request)).isFalse();
    }

    @Test
    @DisplayName("canAuthenticate: should return true when Authorization header is Bearer")
    void canAuthenticate_bearerHeader_shouldReturnTrue() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getHeader("Authorization")).thenReturn("Bearer valid-token");

        assertThat(provider.canAuthenticate(request)).isTrue();
    }

    @Test
    @DisplayName("authenticate: should load the current user and role from the database")
    void authenticate_validToken_shouldReturnStoredUser() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getHeader("Authorization")).thenReturn("Bearer valid-token");
        when(jwtTokenHelper.validateToken("valid-token"))
                .thenReturn(new JwtTokenHelper.TokenSubject("1", 0));
        UserPO stored = user("1", "alice", UserRole.ADMIN, UserStatus.ACTIVE);
        when(userRepository.findById("1")).thenReturn(Optional.of(stored));

        User result = provider.authenticate(request).orElseThrow();

        assertThat(result.getId()).isEqualTo("1");
        assertThat(result.getName()).isEqualTo("alice");
        assertThat(result.getDisplayName()).isEqualTo("Alice");
        assertThat(result.getRole()).isEqualTo(UserRole.ADMIN);
    }

    @Test
    @DisplayName("authenticate: should reject a token whose credential version is stale")
    void authenticate_staleCredentialVersion_shouldReturnEmpty() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getHeader("Authorization")).thenReturn("Bearer valid-token");
        when(jwtTokenHelper.validateToken("valid-token"))
                .thenReturn(new JwtTokenHelper.TokenSubject("1", 1));
        UserPO stored = user("1", "alice", UserRole.USER, UserStatus.ACTIVE);
        stored.setCredentialVersion(2);
        when(userRepository.findById("1")).thenReturn(Optional.of(stored));

        assertThat(provider.authenticate(request)).isEmpty();
    }

    @Test
    @DisplayName("authenticate: should reject disabled users")
    void authenticate_disabledUser_shouldReturnEmpty() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getHeader("Authorization")).thenReturn("Bearer valid-token");
        when(jwtTokenHelper.validateToken("valid-token"))
                .thenReturn(new JwtTokenHelper.TokenSubject("1", 0));
        when(userRepository.findById("1")).thenReturn(Optional.of(user("1", "alice", UserRole.USER, UserStatus.DISABLED)));

        assertThat(provider.authenticate(request)).isEmpty();
    }

    @Test
    @DisplayName("authenticate: should reject tokens whose user no longer exists")
    void authenticate_deletedUser_shouldReturnEmpty() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getHeader("Authorization")).thenReturn("Bearer guest-token");
        when(jwtTokenHelper.validateToken("guest-token"))
                .thenReturn(new JwtTokenHelper.TokenSubject("guest-abcdef123456", 0));
        when(userRepository.findById("guest-abcdef123456")).thenReturn(Optional.empty());

        assertThat(provider.authenticate(request)).isEmpty();
    }

    @Test
    @DisplayName("authenticate: should return empty when token is invalid")
    void authenticate_invalidToken_shouldReturnEmpty() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getHeader("Authorization")).thenReturn("Bearer invalid-token");
        when(jwtTokenHelper.validateToken("invalid-token")).thenReturn(null);

        assertThat(provider.authenticate(request)).isEmpty();
        verify(userRepository, never()).findById(anyString());
    }

    @Test
    @DisplayName("login: should match username case-insensitively and issue a token for the stored user")
    void login_mixedCaseUsername_shouldSucceed() {
        UserPO po = user("u-1", "qa-user", UserRole.USER, UserStatus.ACTIVE);
        po.setPassword(new BCryptPasswordEncoder(4).encode("Password123!"));
        when(userRepository.findByName("qa-user")).thenReturn(Optional.of(po));
        when(jwtTokenHelper.generateToken("u-1", 0)).thenReturn("signed-token");

        String token = provider.login(new LoginRequest("local", "  QA-User ", "Password123!"), CONTEXT);

        assertThat(token).isEqualTo("signed-token");
        verify(userRepository).findByName("qa-user");
        verify(loginAttempts).record(LoginResult.SUCCESS, "qa-user", "u-1", CONTEXT);
    }

    @Test
    @DisplayName("login: should compare the password against a dummy hash and reject an unknown username")
    void login_unknownUsername_shouldThrowAfterPasswordComparison() {
        when(userRepository.findByName("ghost")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> provider.login(new LoginRequest("local", "GHOST", "Password123!"), CONTEXT))
                .isInstanceOf(DatiException.class)
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.AUTH_LOGIN_FAILED);

        ArgumentCaptor<String> storedHash = ArgumentCaptor.forClass(String.class);
        verify(passwordEncoder).matches(eq("Password123!"), storedHash.capture());
        assertThat(storedHash.getValue()).startsWith("$2");
        verify(loginAttempts).record(LoginResult.UNKNOWN_USER, "ghost", null, CONTEXT);
        verify(jwtTokenHelper, never()).generateToken(anyString(), anyInt());
    }

    @Test
    @DisplayName("login: should reject a locked account even with the correct password")
    void login_lockedAccount_shouldRecordLocked() {
        UserPO po = user("u-1", "qa-user", UserRole.USER, UserStatus.ACTIVE);
        po.setPassword(new BCryptPasswordEncoder(4).encode("Password123!"));
        po.setLockedUntil(Instant.now().plus(15, ChronoUnit.MINUTES));
        when(userRepository.findByName("qa-user")).thenReturn(Optional.of(po));
        when(loginAttempts.isLocked(po)).thenReturn(true);

        assertThatThrownBy(() -> provider.login(new LoginRequest("local", "qa-user", "Password123!"), CONTEXT))
                .isInstanceOf(DatiException.class)
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.AUTH_LOGIN_FAILED);

        verify(loginAttempts).record(LoginResult.LOCKED, "qa-user", "u-1", CONTEXT);
        verify(jwtTokenHelper, never()).generateToken(anyString(), anyInt());
    }

    @Test
    @DisplayName("login: should reject a disabled account even with the correct password")
    void login_disabledAccount_shouldRecordDisabled() {
        UserPO po = user("u-1", "qa-user", UserRole.USER, UserStatus.DISABLED);
        po.setPassword(new BCryptPasswordEncoder(4).encode("Password123!"));
        when(userRepository.findByName("qa-user")).thenReturn(Optional.of(po));

        assertThatThrownBy(() -> provider.login(new LoginRequest("local", "qa-user", "Password123!"), CONTEXT))
                .isInstanceOf(DatiException.class)
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.AUTH_LOGIN_FAILED);

        verify(loginAttempts).record(LoginResult.DISABLED, "qa-user", "u-1", CONTEXT);
        verify(jwtTokenHelper, never()).generateToken(anyString(), anyInt());
    }

    @Test
    @DisplayName("login: should record a wrong password")
    void login_wrongPassword_shouldRecordBadPassword() {
        UserPO po = user("u-1", "qa-user", UserRole.USER, UserStatus.ACTIVE);
        po.setPassword(new BCryptPasswordEncoder(4).encode("Password123!"));
        when(userRepository.findByName("qa-user")).thenReturn(Optional.of(po));

        assertThatThrownBy(() -> provider.login(new LoginRequest("local", "qa-user", "WrongPass123"), CONTEXT))
                .isInstanceOf(DatiException.class)
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.AUTH_LOGIN_FAILED);

        verify(loginAttempts).record(LoginResult.BAD_PASSWORD, "qa-user", "u-1", CONTEXT);
        verify(jwtTokenHelper, never()).generateToken(anyString(), anyInt());
    }

    private static UserPO user(String id, String name, UserRole role, UserStatus status) {
        UserPO po = new UserPO();
        po.setId(id);
        po.setName(name);
        po.setDisplayName("Alice");
        po.setPassword("hash");
        po.setRole(role);
        po.setStatus(status);
        return po;
    }

}
