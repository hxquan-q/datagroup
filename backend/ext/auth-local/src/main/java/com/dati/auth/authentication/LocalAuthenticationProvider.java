package com.dati.auth.authentication;

import com.dati.auth.domain.model.LoginName;
import com.dati.auth.domain.model.LoginResult;
import com.dati.auth.domain.model.UserStatus;
import com.dati.auth.domain.service.JwtTokenHelper;
import com.dati.auth.domain.service.LoginAttemptService;
import com.dati.auth.repository.dao.UserRepository;
import com.dati.auth.repository.mapper.UserMapper;
import com.dati.auth.repository.po.UserPO;
import com.dati.auth.server.pojo.LoginRequest;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;

import java.util.Objects;
import java.util.Optional;

@Slf4j
@Component
public class LocalAuthenticationProvider implements AuthenticationProvider {

    private static final String BEARER_PREFIX = "Bearer ";
    private static final String AUTH_HEADER = "Authorization";
    private static final String TYPE = "local";
    private static final String DUMMY_PASSWORD = "timing-equalization-dummy-password";

    private final UserRepository userRepository;
    private final JwtTokenHelper jwtTokenHelper;
    private final BCryptPasswordEncoder passwordEncoder;
    private final LoginAttemptService loginAttempts;
    private final String dummyPasswordHash;

    public LocalAuthenticationProvider(UserRepository userRepository,
                                       JwtTokenHelper jwtTokenHelper,
                                       BCryptPasswordEncoder passwordEncoder,
                                       LoginAttemptService loginAttempts) {
        this.userRepository = userRepository;
        this.jwtTokenHelper = jwtTokenHelper;
        this.passwordEncoder = passwordEncoder;
        this.loginAttempts = loginAttempts;
        this.dummyPasswordHash = passwordEncoder.encode(DUMMY_PASSWORD);
    }

    @Override
    public boolean canAuthenticate(HttpServletRequest request) {
        String authHeader = request.getHeader(AUTH_HEADER);
        return authHeader != null && authHeader.startsWith(BEARER_PREFIX);
    }

    @Override
    public Optional<User> authenticate(HttpServletRequest request) {
        String token = request.getHeader(AUTH_HEADER).substring(BEARER_PREFIX.length());
        JwtTokenHelper.TokenSubject subject = jwtTokenHelper.validateToken(token);
        if (subject == null) {
            return Optional.empty();
        }
        return userRepository.findById(subject.userId())
                .filter(userPO -> userPO.getStatus() == UserStatus.ACTIVE)
                .filter(userPO -> Objects.equals(userPO.getCredentialVersion(), subject.credentialVersion()))
                .map(UserMapper::toUser);
    }

    @Override
    public String login(LoginRequest request, LoginContext context) {
        String loginName = LoginName.normalize(request.name());
        Optional<UserPO> existing = userRepository.findByName(loginName);
        String storedHash = existing.map(UserPO::getPassword).orElse(dummyPasswordHash);
        boolean passwordMatches = passwordEncoder.matches(request.password(), storedHash);

        LoginResult result;
        String userId = null;
        UserPO user = existing.orElse(null);
        if (user == null) {
            result = LoginResult.UNKNOWN_USER;
        } else {
            userId = user.getId();
            if (loginAttempts.isLocked(user)) {
                result = LoginResult.LOCKED;
            } else if (!passwordMatches) {
                result = LoginResult.BAD_PASSWORD;
            } else if (user.getStatus() != UserStatus.ACTIVE) {
                result = LoginResult.DISABLED;
            } else {
                result = LoginResult.SUCCESS;
            }
        }
        loginAttempts.record(result, loginName, userId, context);
        if (user == null || result != LoginResult.SUCCESS) {
            throw new DatiException(ErrorCode.AUTH_LOGIN_FAILED);
        }
        return jwtTokenHelper.generateToken(user.getId(), user.getCredentialVersion());
    }

    @Override
    public boolean supports(String type) {
        return TYPE.equals(type);
    }

}
