package com.dati.config.Interceptor;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.stereotype.Component;

/**
 * Fails application startup when {@link AuthInterceptor} was created without an AuthenticationService,
 * because the interceptor would otherwise let every request through without authentication.
 * Controller slice tests do not load this component and keep the interceptor's pass-through.
 */
@Component
class AuthInterceptorStartupCheck implements InitializingBean {

    private final AuthInterceptor interceptor;

    AuthInterceptorStartupCheck(AuthInterceptor interceptor) {
        this.interceptor = interceptor;
    }

    @Override
    public void afterPropertiesSet() {
        if (!interceptor.hasAuthenticationService()) {
            throw new IllegalStateException(
                "AuthInterceptor was created without an AuthenticationService; refusing to start without request authentication");
        }
    }
}
