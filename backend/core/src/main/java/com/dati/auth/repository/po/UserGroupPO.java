package com.dati.auth.repository.po;

import com.dati.base.pojo.BasePO;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "user_group", uniqueConstraints = @UniqueConstraint(
        name = "uk_user_group_name",
        columnNames = {"name"}))
public class UserGroupPO extends BasePO {

    @Column(length = 64, nullable = false)
    private String name;

    @Column(length = 256)
    private String description;
}
