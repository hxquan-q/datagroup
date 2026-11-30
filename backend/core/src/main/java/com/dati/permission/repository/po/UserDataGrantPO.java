package com.dati.permission.repository.po;

import com.dati.base.pojo.BasePO;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.Setter;

/**
 * Row-level data grant: user may see rows whose permission-dimension column equals grantValue.
 * grantKey matches the metric's permissionDimension name (e.g. "line").
 */
@Getter
@Setter
@Entity
@Table(name = "user_data_grant", uniqueConstraints = @UniqueConstraint(
        name = "uk_user_data_grant",
        columnNames = {"user_id", "data_source_id", "grant_key", "grant_value"}))
public class UserDataGrantPO extends BasePO {

    @Column(name = "user_id", length = 64, nullable = false)
    private String userId;

    /** Data source the grant applies to; same dimension value in other sources stays invisible. */
    @jakarta.persistence.Column(name = "data_source_id", nullable = false)
    private String dataSourceId;

    @Column(name = "grant_key", length = 128, nullable = false)
    private String grantKey;

    @Column(name = "grant_value", length = 256, nullable = false)
    private String grantValue;
}
