package com.dati.auth.server.pojo;

import com.dati.auth.domain.model.UserRole;
import com.dati.auth.domain.model.UserStatus;
import lombok.Data;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

@Data
public class UserAccountVO {

    private String id;
    private String name;
    private String displayName;
    private UserRole role;
    private UserStatus status;
    private Instant lockedUntil;
    private Instant lastLoginAt;
    private String org;
    private String dept;
    private List<UserGroupBriefVO> groups = new ArrayList<>();
}
