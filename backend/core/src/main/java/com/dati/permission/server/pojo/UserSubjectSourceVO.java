package com.dati.permission.server.pojo;

import lombok.Data;

@Data
public class UserSubjectSourceVO {

    private String principalType;
    private String principalId;
    private String principalName;
}
