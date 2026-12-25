package com.dati.auth.domain.service;

import com.dati.auth.authentication.User;
import com.dati.auth.domain.model.UserStatus;
import com.dati.auth.repository.dao.UserRepository;
import com.dati.auth.repository.mapper.UserMapper;
import com.dati.auth.server.pojo.UserBriefVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Slf4j
@Service
public class UserService {

    private final UserRepository userRepository;

    public UserService(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    public Map<String, User> getUserMap(Collection<String> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return Map.of();
        }
        return userRepository.findAllById(userIds).stream()
                .map(UserMapper::toUser)
                .collect(Collectors.toMap(User::getId, u -> u));
    }

    /** Total number of accounts, including disabled ones. */
    public long countUsers() {
        return userRepository.count();
    }

    /** Active accounts matching the keyword in login or display name, returned with minimal fields. */
    public List<UserBriefVO> searchUsers(String keyword) {
        if (keyword == null || keyword.isBlank()) {
            return List.of();
        }
        return userRepository.searchByStatusAndKeyword(UserStatus.ACTIVE, escapeLike(keyword))
                .stream()
                .map(po -> {
                    UserBriefVO vo = new UserBriefVO();
                    vo.setId(po.getId());
                    vo.setName(po.getName());
                    vo.setDisplayName(po.getDisplayName());
                    return vo;
                })
                .toList();
    }

    private static String escapeLike(String value) {
        return value.replace("!", "!!")
                .replace("%", "!%")
                .replace("_", "!_");
    }

}
