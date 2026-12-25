package com.dati.auth.server.pojo;

import com.dati.auth.domain.model.LoginResult;
import lombok.Data;

import java.time.Instant;

/** One recorded login attempt, as the login log page shows it. */
@Data
public class LoginLogVO {

    private String id;

    private String loginName;

    private String userId;

    private LoginResult result;

    private String clientIp;

    private String peerIp;

    private String userAgent;

    private Instant createdAt;
}
