package com.dati.auth.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.time.Clock;

/**
 * Local credential mechanisms configuration.
 * Exposes the password hasher and the clock used by login attempts as single beans so
 * algorithm tuning and time-dependent tests happen in one place.
 */
@Configuration
public class LocalAuthConfig {

    @Bean
    public BCryptPasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }
}
