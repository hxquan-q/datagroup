package com.dati.config.Interceptor;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a controller method that authenticated regular users may call. Every other endpoint under
 * {@code /v1} is limited to administrators by {@link AuthInterceptor}, except the public
 * {@code POST /v1/auth/login}, which requires no login. {@link AuthInterceptor} calls
 * {@code HandlerMethod.getMethodAnnotation(OpenToUsers.class)}, which resolves this annotation through the method's
 * type hierarchy, so a declaration on the handler method itself, on an interface default method, or on a superclass
 * method is found. {@code EndpointAccessContractTest} reads it with the same method, so the endpoints the interceptor
 * opens and the expected open list stay in agreement. Put the annotation directly on the controller method that
 * serves the endpoint, so that opening the controller shows which endpoints are open to regular users without
 * tracing interfaces or superclasses.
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
