package com.dati.auth.server.pojo;

import io.swagger.v3.oas.annotations.media.Schema;

/** Account count in one (organization, department) bucket; a null value means unassigned. */
public record UserDepartmentCountVO(@Schema(nullable = true) String org,
                                    @Schema(nullable = true) String dept,
                                    long userCount) {
}
