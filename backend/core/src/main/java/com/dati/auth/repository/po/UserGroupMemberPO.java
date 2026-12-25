package com.dati.auth.repository.po;

import com.dati.base.pojo.BasePO;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "user_group_member",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_user_group_member",
                columnNames = {"group_id", "user_id"}),
        indexes = @Index(name = "idx_user_group_member_user", columnList = "user_id"))
public class UserGroupMemberPO extends BasePO {

    @Column(name = "group_id", length = 36, nullable = false)
    private String groupId;

    @Column(name = "user_id", length = 36, nullable = false)
    private String userId;
}
