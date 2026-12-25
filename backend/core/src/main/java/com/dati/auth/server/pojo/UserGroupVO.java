package com.dati.auth.server.pojo;

import lombok.Data;

@Data
public class UserGroupVO {

    private String id;
    private String name;
    private String description;
    private int memberCount;
    private boolean builtIn;
}
