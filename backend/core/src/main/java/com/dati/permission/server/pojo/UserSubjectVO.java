package com.dati.permission.server.pojo;

import lombok.Data;

import java.util.List;

@Data
public class UserSubjectVO {

    private String subjectId;
    private String subjectName;
    private List<UserSubjectSourceVO> sources;
}
