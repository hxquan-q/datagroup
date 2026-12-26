package com.dati.config.Interceptor;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a controller method that authenticated regular users may call. Every other endpoint under
 * {@code /v1} is limited to administrators by {@link AuthInterceptor}, except the public
 * {@code POST /v1/auth/login}, which requires no login. The interceptor reads this annotation from the controller
 * handler method itself, so place it on the controller method rather than on an interface default method or a
 * proxy method.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface OpenToUsers {

    /**
     * Whether the method stays reachable while the account is required to change its password.
     * Only the current-user profile and password-change endpoints set this.
     */
    boolean whilePasswordChangeRequired() default false;
}
