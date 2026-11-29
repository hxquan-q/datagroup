package com.dati.auth.server.controller;

import com.dati.auth.authentication.User;
import com.dati.auth.domain.model.LoginName;
import com.dati.auth.repository.dao.UserRepository;
import com.dati.auth.repository.mapper.UserMapper;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.base.pojo.IdResponse;
import com.dati.permission.domain.service.PermissionService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Admin-only account creation; self-registration does not exist. */
@RestController
@RequestMapping("/v1/users")
public class UserAdminController {

    private final UserRepository userRepository;
    private final BCryptPasswordEncoder passwordEncoder;
    private final PermissionService permissionService;

    public UserAdminController(UserRepository userRepository,
                               BCryptPasswordEncoder passwordEncoder,
                               PermissionService permissionService) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.permissionService = permissionService;
    }

    public record CreateUserRequest(
        @NotBlank @Size(max = 64) String name,
        @Size(max = 128) String displayName,
        @NotBlank @Size(min = 6, max = 128) String password) {
    }

    @PostMapping
    public IdResponse createUser(@Valid @RequestBody CreateUserRequest request) {
        User current = RequestContext.getUser();
        if (current == null || !permissionService.isAdmin(current.getName())) {
            throw new DatiException(ErrorCode.PERMISSION_DENIED);
        }
        String name = LoginName.normalize(request.name());
        if (name.isEmpty()) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, "name must not be blank");
        }
        if (userRepository.findByName(name).isPresent()) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, "user name already exists: " + name);
        }
        User user = new User();
        user.setName(name);
        user.setDisplayName(request.displayName() == null || request.displayName().isBlank()
            ? name : request.displayName());
        var saved = userRepository.save(UserMapper.toUserPO(user, passwordEncoder.encode(request.password())));
        return new IdResponse(saved.getId());
    }
}
