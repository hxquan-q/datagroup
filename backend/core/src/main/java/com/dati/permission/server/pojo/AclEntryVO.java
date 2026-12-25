package com.dati.permission.server.pojo;

import lombok.Data;

import java.time.Instant;

@Data
public class AclEntryVO {

    private String id;
    private String principalType;
    private String principalId;
    private String principalName;
    private String loginName;
    private Integer memberCount;
    private String permission;
    private String createdBy;
    private String createdByName;
    private Instant createdAt;
}
