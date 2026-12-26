package com.dati.config.Interceptor;

import com.dati.auth.authentication.User;
import com.dati.auth.domain.service.AuthenticationService;
import com.dati.base.ClientAddressResolver;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.NonNull;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.AsyncHandlerInterceptor;

import java.util.Optional;

@Component
public class AuthInterceptor implements AsyncHandlerInterceptor {

    private static final String BEARER_CHALLENGE = "Bearer";

    private final AuthenticationService authenticationService;
    private final ClientAddressResolver clientAddressResolver;

    public AuthInterceptor(@Autowired(required = false) AuthenticationService authenticationService,
                           ClientAddressResolver clientAddressResolver) {
        this.authenticationService = authenticationService;
        this.clientAddressResolver = clientAddressResolver;
    }

    /**
     * Rejects unauthenticated requests with the unified {@code ErrorResponse} body
     * (AUTH002 for a rejected token, AUTH009 when no credentials were supplied).
     * Authenticated accounts that must change their password may reach only endpoints marked
     * {@link OpenToUsers#whilePasswordChangeRequired()}; all other endpoints outside
     * {@link OpenToUsers} require an administrator. The request context is written only after
     * these checks pass, so a rejected request leaves no user behind on the thread.
     */
    @Override
    public boolean preHandle(@NonNull HttpServletRequest request, @NonNull HttpServletResponse response, @NonNull Object handler) {
        if (authenticationService == null) {
            return true;
        }
        Optional<User> authenticated = authenticationService.authenticate(request);
        if (authenticated.isEmpty()) {
            response.setHeader(HttpHeaders.WWW_AUTHENTICATE, BEARER_CHALLENGE);
            throw new DatiException(hasCredentials(request)
                    ? ErrorCode.AUTH_TOKEN_INVALID
                    : ErrorCode.AUTH_TOKEN_REQUIRED);
        }
        User user = authenticated.get();
        OpenToUsers open = openToUsers(handler);
        if (user.isPasswordChangeRequired() && (open == null || !open.whilePasswordChangeRequired())) {
            throw new DatiException(ErrorCode.AUTH_PASSWORD_CHANGE_REQUIRED);
        }
        if (!user.isAdmin() && open == null) {
            throw new DatiException(ErrorCode.PERMISSION_DENIED);
        }
        ClientAddressResolver.ClientAddress address = clientAddressResolver.resolve(request);
        RequestContext.setUser(user);
        RequestContext.setClientCall(new RequestContext.ClientCall(address.clientIp(),
            request.getHeader(HttpHeaders.USER_AGENT), null, null, address.peerIp(), null));
        return true;
    }

    @Override
    public void afterConcurrentHandlingStarted(@NonNull HttpServletRequest request, @NonNull HttpServletResponse response, @NonNull Object handler) {
        RequestContext.clear();
    }

    @Override
    public void afterCompletion(@NonNull HttpServletRequest request, @NonNull HttpServletResponse response, @NonNull Object handler, Exception ex) {
        RequestContext.clear();
    }

    private static boolean hasCredentials(HttpServletRequest request) {
        String authorization = request.getHeader(HttpHeaders.AUTHORIZATION);
        return authorization != null && !authorization.isBlank();
    }

    /** Whether an AuthenticationService was injected; controller slice tests run without one. */
    boolean hasAuthenticationService() {
        return authenticationService != null;
    }

    private static OpenToUsers openToUsers(Object handler) {
        return handler instanceof HandlerMethod method ? method.getMethodAnnotation(OpenToUsers.class) : null;
    }

}
