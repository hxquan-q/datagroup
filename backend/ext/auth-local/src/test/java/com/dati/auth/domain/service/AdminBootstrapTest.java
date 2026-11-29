package com.dati.auth.domain.service;

import com.dati.auth.repository.dao.UserRepository;
import com.dati.auth.repository.po.UserPO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@DisplayName("AdminBootstrap Tests")
class AdminBootstrapTest {

    private final UserRepository userRepository = mock(UserRepository.class);
    private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder();

    private AdminBootstrap bootstrap(String adminUsers, String adminPassword) {
        return new AdminBootstrap(userRepository, passwordEncoder, adminUsers, adminPassword);
    }

    @Test
    @DisplayName("run: should create the first admin account when no users exist")
    void run_noUsers_shouldCreateAdmin() {
        when(userRepository.count()).thenReturn(0L);

        bootstrap("admin,ops", "secret123").run(new DefaultApplicationArguments());

        verify(userRepository).save(argThat((UserPO po) ->
                "admin".equals(po.getName())
                        && po.getPassword() != null
                        && passwordEncoder.matches("secret123", po.getPassword())));
    }

    @Test
    @DisplayName("run: should skip creation when user records exist")
    void run_existingUsers_shouldSkip() {
        when(userRepository.count()).thenReturn(3L);

        bootstrap("admin", "secret123").run(new DefaultApplicationArguments());

        verify(userRepository, never()).save(any());
    }

    @Test
    @DisplayName("run: should not create an account without a configured password")
    void run_blankPassword_shouldSkip() {
        when(userRepository.count()).thenReturn(0L);

        bootstrap("admin", "").run(new DefaultApplicationArguments());

        verify(userRepository, never()).save(any());
    }

    @Test
    @DisplayName("run: should normalize the admin login name")
    void run_uppercaseName_shouldNormalize() {
        when(userRepository.count()).thenReturn(0L);

        bootstrap("  Admin  ", "secret123").run(new DefaultApplicationArguments());

        verify(userRepository).save(argThat((UserPO po) -> "admin".equals(po.getName())));
    }
}
