package com.dati.config;

import com.dati.auth.domain.service.AuthenticationService;
import com.dati.base.ClientAddressResolver;
import com.dati.config.Interceptor.AuthInterceptor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

@DisplayName("AuthInterceptor startup check tests")
class AuthInterceptorStartupCheckTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(InterceptorPackageConfig.class);

    @Test
    @DisplayName("Application startup fails when AuthInterceptor has no AuthenticationService")
    void failsWhenAuthenticationServiceIsMissing() {
        runner.run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasRootCauseInstanceOf(IllegalStateException.class)
                    .rootCause().hasMessageContaining("AuthenticationService");
        });
    }

    @Test
    @DisplayName("Application startup succeeds when AuthInterceptor has an AuthenticationService")
    void startsWhenAuthenticationServiceIsPresent() {
        runner.withBean(AuthenticationService.class, () -> mock(AuthenticationService.class))
                .run(context -> assertThat(context).hasNotFailed());
    }

    @Configuration(proxyBeanMethods = false)
    @ComponentScan(basePackageClasses = AuthInterceptor.class)
    @Import(ClientAddressResolver.class)
    static class InterceptorPackageConfig {
    }
}
