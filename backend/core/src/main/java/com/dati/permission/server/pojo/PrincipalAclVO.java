package com.dati.permission.server.pojo;

import lombok.Data;

import java.time.Instant;

@Data
public class PrincipalAclVO {

    private String id;
    private String resourceId;
    private String resourceName;
    private String permission;
    private String createdBy;
    private String createdByName;
    private Instant createdAt;
}
