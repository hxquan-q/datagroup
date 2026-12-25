package com.dati.config.Interceptor;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a controller method that authenticated regular users may call. Every other endpoint under
 * {@code /v1} is limited to administrators by {@link AuthInterceptor}.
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
