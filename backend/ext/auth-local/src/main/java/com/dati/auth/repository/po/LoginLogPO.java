package com.dati.auth.repository.po;

import com.dati.auth.domain.model.LoginResult;
import com.dati.base.pojo.BasePO;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import lombok.experimental.FieldNameConstants;

@Getter
@Setter
@Entity
@Table(name = "login_log")
@FieldNameConstants
public class LoginLogPO extends BasePO {

    @Column(name = "login_name", length = 64, nullable = false)
    private String loginName;

    @Column(name = "user_id", length = 36)
    private String userId;

    @Enumerated(EnumType.STRING)
    @Column(name = "result", nullable = false, columnDefinition = "varchar(16)")
    private LoginResult result;

    @Column(name = "client_ip", length = 45)
    private String clientIp;

    @Column(name = "peer_ip", length = 45)
    private String peerIp;

    @Column(name = "user_agent", length = 512)
    private String userAgent;

}
