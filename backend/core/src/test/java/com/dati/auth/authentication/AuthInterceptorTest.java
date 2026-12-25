package com.dati.auth.authentication;

import com.dati.auth.domain.model.UserRole;
import com.dati.auth.domain.service.AuthenticationService;
import com.dati.base.ClientAddressResolver;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.config.Interceptor.AuthInterceptor;
import com.dati.config.Interceptor.OpenToUsers;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.web.method.HandlerMethod;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

@DisplayName("AuthInterceptor Tests")
class AuthInterceptorTest {

    private HttpServletRequest request;
    private HttpServletResponse response;
    private AuthenticationService authenticationService;
    private ClientAddressResolver clientAddressResolver;

    @BeforeEach
    void setUp() {
        request = mock(HttpServletRequest.class);
        response = mock(HttpServletResponse.class);
        authenticationService = mock(AuthenticationService.class);
        clientAddressResolver = new ClientAddressResolver(new MockEnvironment());
    }

    @AfterEach
    void tearDown() {
        RequestContext.clear();
    }

    @Test
    @DisplayName("Should succeed and set user when an ordinary user calls an open endpoint")
    void serviceReturnsUser_onOpenEndpoint_shouldSetRequestContextAndPass() throws Exception {
        User user = user(UserRole.USER, false);
        when(authenticationService.authenticate(request)).thenReturn(Optional.of(user));
        when(request.getRemoteAddr()).thenReturn("10.20.30.40");
        when(request.getHeader(HttpHeaders.USER_AGENT)).thenReturn("TestClient/1.0");

        AuthInterceptor interceptor = new AuthInterceptor(authenticationService, clientAddressResolver);
        boolean result = interceptor.preHandle(request, response, handler("open"));

        assertThat(result).isTrue();
        verify(response, never()).setStatus(anyInt());
        assertThat(RequestContext.getUser()).isEqualTo(user);
        assertThat(RequestContext.clientCall()).isEqualTo(
            new RequestContext.ClientCall("10.20.30.40", "TestClient/1.0", null, null, "10.20.30.40", null));
    }

    @Test
    @DisplayName("Should allow an administrator to call an unmarked endpoint")
    void administrator_onUnmarkedEndpoint_shouldPass() throws Exception {
        User admin = user(UserRole.ADMIN, false);
        when(authenticationService.authenticate(request)).thenReturn(Optional.of(admin));

        AuthInterceptor interceptor = new AuthInterceptor(authenticationService, clientAddressResolver);

        assertThat(interceptor.preHandle(request, response, handler("adminOnly"))).isTrue();
        assertThat(RequestContext.getUser()).isEqualTo(admin);
    }

    @Test
    @DisplayName("Should reject an ordinary user on an unmarked endpoint without writing the request context")
    void ordinaryUser_onUnmarkedEndpoint_shouldThrowPermissionDeniedAndLeaveNoUser() throws Exception {
        User user = user(UserRole.USER, false);
        when(authenticationService.authenticate(request)).thenReturn(Optional.of(user));

        AuthInterceptor interceptor = new AuthInterceptor(authenticationService, clientAddressResolver);

        assertThatThrownBy(() -> interceptor.preHandle(request, response, handler("adminOnly")))
            .isInstanceOfSatisfying(DatiException.class,
                error -> assertThat(error.getCode()).isEqualTo(ErrorCode.PERMISSION_DENIED));
        assertThat(RequestContext.getUser()).isNull();
        assertThat(RequestContext.clientCall()).isNull();
    }

    @Test
    @DisplayName("Should reject an ordinary user when the handler is not a controller method")
    void ordinaryUser_onNonHandlerMethod_shouldThrowPermissionDenied() {
        User user = user(UserRole.USER, false);
        when(authenticationService.authenticate(request)).thenReturn(Optional.of(user));

        AuthInterceptor interceptor = new AuthInterceptor(authenticationService, clientAddressResolver);

        assertThatThrownBy(() -> interceptor.preHandle(request, response, new Object()))
            .isInstanceOfSatisfying(DatiException.class,
                error -> assertThat(error.getCode()).isEqualTo(ErrorCode.PERMISSION_DENIED));
        assertThat(RequestContext.getUser()).isNull();
    }

    @Test
    @DisplayName("Should reject an account required to change its password unless the endpoint allows it")
    void passwordChangeRequired_onOtherEndpoint_shouldThrowAuth010() throws Exception {
        User user = user(UserRole.USER, true);
        when(authenticationService.authenticate(request)).thenReturn(Optional.of(user));

        AuthInterceptor interceptor = new AuthInterceptor(authenticationService, clientAddressResolver);

        assertThatThrownBy(() -> interceptor.preHandle(request, response, handler("open")))
            .isInstanceOfSatisfying(DatiException.class,
                error -> assertThat(error.getCode()).isEqualTo(ErrorCode.AUTH_PASSWORD_CHANGE_REQUIRED));
        assertThat(RequestContext.getUser()).isNull();
        assertThat(RequestContext.clientCall()).isNull();
    }

    @Test
    @DisplayName("Should require an administrator with a pending password change to change it first")
    void passwordChangeRequiredAdministrator_onAdminEndpoint_shouldThrowAuth010() throws Exception {
        User admin = user(UserRole.ADMIN, true);
        when(authenticationService.authenticate(request)).thenReturn(Optional.of(admin));

        AuthInterceptor interceptor = new AuthInterceptor(authenticationService, clientAddressResolver);

        assertThatThrownBy(() -> interceptor.preHandle(request, response, handler("adminOnly")))
            .isInstanceOfSatisfying(DatiException.class,
                error -> assertThat(error.getCode()).isEqualTo(ErrorCode.AUTH_PASSWORD_CHANGE_REQUIRED));
        assertThat(RequestContext.getUser()).isNull();
    }

    @Test
    @DisplayName("Should allow the profile and password-change endpoints while a password change is required")
    void passwordChangeRequired_onAllowedEndpoints_shouldPass() throws Exception {
        for (String endpoint : List.of("profile", "passwordChange")) {
            RequestContext.clear();
            User user = user(UserRole.USER, true);
            when(authenticationService.authenticate(request)).thenReturn(Optional.of(user));

            AuthInterceptor interceptor = new AuthInterceptor(authenticationService, clientAddressResolver);

            assertThat(interceptor.preHandle(request, response, handler(endpoint))).isTrue();
            assertThat(RequestContext.getUser()).isEqualTo(user);
        }
    }

    @Test
    @DisplayName("A denied request must not leave its user for the next unauthenticated request on the thread")
    void deniedRequest_leavesNoUserForNextRequest() throws Exception {
        User user = user(UserRole.USER, false);
        when(request.getHeader(HttpHeaders.AUTHORIZATION)).thenReturn(null);
        when(authenticationService.authenticate(request)).thenReturn(Optional.of(user), Optional.empty());

        AuthInterceptor interceptor = new AuthInterceptor(authenticationService, clientAddressResolver);

        assertThatThrownBy(() -> interceptor.preHandle(request, response, handler("adminOnly")))
            .isInstanceOfSatisfying(DatiException.class,
                error -> assertThat(error.getCode()).isEqualTo(ErrorCode.PERMISSION_DENIED));
        assertThat(RequestContext.getUser()).isNull();
        assertThat(RequestContext.clientCall()).isNull();

        assertThatThrownBy(() -> interceptor.preHandle(request, response, handler("adminOnly")))
            .isInstanceOfSatisfying(DatiException.class,
                error -> assertThat(error.getCode()).isEqualTo(ErrorCode.AUTH_TOKEN_REQUIRED));
        assertThat(RequestContext.getUser()).isNull();
        assertThat(RequestContext.clientCall()).isNull();
    }

    @Test
    @DisplayName("Should throw AUTH_TOKEN_INVALID with a Bearer challenge when the token is rejected")
    void serviceReturnsEmpty_withToken_shouldThrowTokenInvalid() {
        when(request.getHeader(HttpHeaders.AUTHORIZATION)).thenReturn("Bearer not.a.jwt");
        when(authenticationService.authenticate(request)).thenReturn(Optional.empty());

        AuthInterceptor interceptor = new AuthInterceptor(authenticationService, clientAddressResolver);

        assertThatThrownBy(() -> interceptor.preHandle(request, response, new Object()))
                .isInstanceOf(DatiException.class)
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.AUTH_TOKEN_INVALID);
        verify(response).setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        assertThat(RequestContext.getUser()).isNull();
    }

    @Test
    @DisplayName("Should throw AUTH_TOKEN_REQUIRED when no credentials are supplied")
    void serviceReturnsEmpty_withoutToken_shouldThrowTokenRequired() {
        when(request.getHeader(HttpHeaders.AUTHORIZATION)).thenReturn(null);
        when(authenticationService.authenticate(request)).thenReturn(Optional.empty());

        AuthInterceptor interceptor = new AuthInterceptor(authenticationService, clientAddressResolver);

        assertThatThrownBy(() -> interceptor.preHandle(request, response, new Object()))
                .isInstanceOf(DatiException.class)
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.AUTH_TOKEN_REQUIRED);
        verify(response).setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
    }

    @Test
    @DisplayName("Should bypass all checks when authenticationService is null (e.g. @WebMvcTest)")
    void serviceIsNull_shouldBypass() {
        AuthInterceptor interceptor = new AuthInterceptor(null, clientAddressResolver);
        boolean result = interceptor.preHandle(request, response, new Object());

        assertThat(result).isTrue();
        verify(authenticationService, never()).authenticate(request);
        verify(response, never()).setStatus(anyInt());
    }

    private User user(UserRole role, boolean passwordChangeRequired) {
        User user = new User();
        user.setId("1");
        user.setName("alice");
        user.setRole(role);
        user.setPasswordChangeRequired(passwordChangeRequired);
        return user;
    }

    private HandlerMethod handler(String name) throws NoSuchMethodException {
        Method method = Endpoint.class.getDeclaredMethod(name);
        return new HandlerMethod(new Endpoint(), method);
    }

    static class Endpoint {

        @OpenToUsers
        public void open() {
        }

        @OpenToUsers(whilePasswordChangeRequired = true)
        public void passwordChange() {
        }

        @OpenToUsers(whilePasswordChangeRequired = true)
        public void profile() {
        }

        public void adminOnly() {
        }
    }
}
