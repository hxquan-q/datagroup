package com.dati.auth.domain.service;

import com.dati.auth.authentication.User;
import com.dati.auth.domain.model.LoginName;
import com.dati.auth.repository.dao.UserRepository;
import com.dati.auth.repository.mapper.UserMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * Creates the first administrator account on a fresh installation so the operator can sign in.
 * Any existing user record suppresses the bootstrap; the password comes from auth.admin-password.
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
        if (userRepository.count() > 0) {
            return;
        }
        String name = LoginName.normalize(adminUsers.split(",")[0].trim());
        if (name.isEmpty()) {
            return;
        }
        if (adminPassword == null || adminPassword.isBlank()) {
            log.warn("No user accounts exist; set ADMIN_PASSWORD to bootstrap administrator '{}'", name);
            return;
        }
        User user = new User();
        user.setName(name);
        user.setDisplayName(name);
        userRepository.save(UserMapper.toUserPO(user, passwordEncoder.encode(adminPassword)));
        log.info("Bootstrap administrator account '{}' created", name);
    }
}
