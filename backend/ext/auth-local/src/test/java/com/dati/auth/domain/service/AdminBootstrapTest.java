package com.dati.auth.domain.service;

import com.dati.auth.domain.model.UserRole;
import com.dati.auth.repository.dao.UserRepository;
import com.dati.auth.repository.po.UserPO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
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
        when(userRepository.existsByRole(UserRole.ADMIN)).thenReturn(false);
        when(userRepository.count()).thenReturn(0L);

        bootstrap("admin,ops", "secret123").run(new DefaultApplicationArguments());

        verify(userRepository).save(argThat((UserPO po) ->
                "admin".equals(po.getName())
                        && po.getRole() == UserRole.ADMIN
                        && Boolean.FALSE.equals(po.getMustChangePassword())
                        && po.getPassword() != null
                        && passwordEncoder.matches("secret123", po.getPassword())));
    }

    @Test
    @DisplayName("run: should do nothing when an administrator already exists")
    void run_existingAdmin_shouldSkip() {
        when(userRepository.existsByRole(UserRole.ADMIN)).thenReturn(true);

        bootstrap("ops", "secret123").run(new DefaultApplicationArguments());

        verify(userRepository, never()).save(any());
        verify(userRepository, never()).findByName(anyString());
        verify(userRepository, never()).count();
    }

    @Test
    @DisplayName("run: should promote configured existing users after an upgrade")
    void run_existingUsersWithoutAdmin_shouldPromoteConfigured() {
        when(userRepository.existsByRole(UserRole.ADMIN)).thenReturn(false);
        when(userRepository.count()).thenReturn(3L);
        UserPO admin = user("admin");
        UserPO ops = user("ops");
        when(userRepository.findByName("admin")).thenReturn(Optional.of(admin));
        when(userRepository.findByName("ops")).thenReturn(Optional.of(ops));

        bootstrap(" Admin , OPS , ghost", "secret123").run(new DefaultApplicationArguments());

        assertThat(admin.getRole()).isEqualTo(UserRole.ADMIN);
        assertThat(ops.getRole()).isEqualTo(UserRole.ADMIN);
        verify(userRepository).findByName("ghost");
        verify(userRepository, never()).findByName("Admin");
        verify(userRepository, never()).findByName("OPS");
    }

    @Test
    @DisplayName("run: should save promoted accounts in one batch so partial promotion cannot happen")
    void run_existingUsersWithoutAdmin_shouldPromoteInOneBatch() {
        when(userRepository.existsByRole(UserRole.ADMIN)).thenReturn(false);
        when(userRepository.count()).thenReturn(2L);
        UserPO admin = user("admin");
        UserPO ops = user("ops");
        when(userRepository.findByName("admin")).thenReturn(Optional.of(admin));
        when(userRepository.findByName("ops")).thenReturn(Optional.of(ops));

        bootstrap("admin,ops", "secret123").run(new DefaultApplicationArguments());

        verify(userRepository).saveAll(List.of(admin, ops));
        verify(userRepository, never()).save(any());
    }

    @Test
    @DisplayName("run: should explain an empty ADMIN_USERS list when users exist without an administrator")
    void run_existingUsersWithoutAdminAndEmptyAdminUsers_shouldFailClearly() {
        when(userRepository.existsByRole(UserRole.ADMIN)).thenReturn(false);
        when(userRepository.count()).thenReturn(2L);

        assertThatThrownBy(() -> bootstrap("  ,  ", "secret123").run(new DefaultApplicationArguments()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ADMIN_USERS is empty")
                .hasMessageNotContaining("matches an existing user");
        verify(userRepository, never()).findByName(anyString());
        verify(userRepository, never()).saveAll(any());
    }

    @Test
    @DisplayName("run: should fail startup when users exist and no configured name matches")
    void run_existingUsersAndNoConfiguredMatch_shouldFail() {
        when(userRepository.existsByRole(UserRole.ADMIN)).thenReturn(false);
        when(userRepository.count()).thenReturn(2L);
        when(userRepository.findByName("ghost")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> bootstrap("ghost", "secret123").run(new DefaultApplicationArguments()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ADMIN_USERS")
                .hasMessageContaining("ghost");
        verify(userRepository, never()).save(any());
    }

    @Test
    @DisplayName("run: should not create an account without a configured password")
    void run_blankPassword_shouldSkip() {
        when(userRepository.existsByRole(UserRole.ADMIN)).thenReturn(false);
        when(userRepository.count()).thenReturn(0L);

        bootstrap("admin", "").run(new DefaultApplicationArguments());

        verify(userRepository, never()).save(any());
    }

    @Test
    @DisplayName("run: should normalize the admin login name")
    void run_uppercaseName_shouldNormalize() {
        when(userRepository.existsByRole(UserRole.ADMIN)).thenReturn(false);
        when(userRepository.count()).thenReturn(0L);

        bootstrap("  Admin  ", "secret123").run(new DefaultApplicationArguments());

        verify(userRepository).save(argThat((UserPO po) ->
                "admin".equals(po.getName()) && po.getRole() == UserRole.ADMIN));
    }

    private static UserPO user(String name) {
        UserPO po = new UserPO();
        po.setId("id-" + name);
        po.setName(name);
        po.setPassword("hash");
        po.setDisplayName(name);
        po.setRole(UserRole.USER);
        return po;
    }
}
