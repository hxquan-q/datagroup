package com.dati.system.repository;

import com.dati.system.domain.service.NetworkAccessService.AccessScope;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "system_network_access")
public class NetworkAccessSettingsPO {
    @Id
    private String id = "default";

    @Column(length = 255)
    private String publicBaseUrl;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private AccessScope accessScope;
}
