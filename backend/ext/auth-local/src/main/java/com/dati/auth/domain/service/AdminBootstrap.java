package com.dati.auth.domain.service;

import com.dati.auth.authentication.User;
import com.dati.auth.domain.model.LoginName;
import com.dati.auth.domain.model.UserRole;
import com.dati.auth.repository.dao.UserRepository;
import com.dati.auth.repository.mapper.UserMapper;
import com.dati.auth.repository.po.UserPO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * Ensures the installation has an administrator account. An existing administrator suppresses
 * all bootstrap work; otherwise the first configured login name creates the account on an empty
 * database, or existing accounts named in auth.admin-users are promoted after an upgrade.
 */
@Slf4j
@Component
public class AdminBootstrap implements ApplicationRunner {

    private final UserRepository userRepository;
    private final BCryptPasswordEncoder passwordEncoder;
    private final String adminUsers;
    private final String adminPassword;

    public AdminBootstrap(UserRepository userRepository,
                          BCryptPasswordEncoder passwordEncoder,
                          @Value("${auth.admin-users:}") String adminUsers,
                          @Value("${auth.admin-password:}") String adminPassword) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.adminUsers = adminUsers;
        this.adminPassword = adminPassword;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (userRepository.existsByRole(UserRole.ADMIN)) {
            return;
        }
        if (userRepository.count() == 0) {
            createFirstAdmin();
            return;
        }
        promoteConfiguredAdmins();
    }

    private void createFirstAdmin() {
        List<String> names = configuredAdminNames();
        if (names.isEmpty()) {
            return;
        }
        String name = names.getFirst();
        if (adminPassword == null || adminPassword.isBlank()) {
            log.warn("No user accounts exist; set ADMIN_PASSWORD to bootstrap administrator '{}'", name);
            return;
        }
        User user = new User();
        user.setName(name);
        user.setDisplayName(name);
        user.setRole(UserRole.ADMIN);
        userRepository.save(UserMapper.toUserPO(user, passwordEncoder.encode(adminPassword)));
        log.info("Bootstrap administrator account '{}' created", name);
    }

    private void promoteConfiguredAdmins() {
        List<String> names = configuredAdminNames();
        int promoted = 0;
        for (String name : names) {
            Optional<UserPO> existing = userRepository.findByName(name);
            if (existing.isPresent()) {
                existing.get().setRole(UserRole.ADMIN);
                userRepository.save(existing.get());
                promoted++;
            }
        }
        if (promoted == 0) {
            throw new IllegalStateException(
                    "No administrator account exists and none of the configured ADMIN_USERS matches an existing user: "
                            + String.join(", ", names));
        }
        log.info("Promoted {} configured account(s) to administrator", promoted);
    }

    private List<String> configuredAdminNames() {
        return Arrays.stream(adminUsers.split(","))
                .map(String::trim)
                .map(LoginName::normalize)
                .filter(name -> !name.isEmpty())
                .distinct()
                .toList();
    }
}
