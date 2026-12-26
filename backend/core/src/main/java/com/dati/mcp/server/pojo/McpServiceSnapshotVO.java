package com.dati.mcp.server.pojo;

import com.dati.base.pojo.BaseResourceVO;
import com.dati.mcp.domain.model.McpServiceReleaseSummary;
import lombok.Data;
import lombok.EqualsAndHashCode;

@EqualsAndHashCode(callSuper = true)
@Data
public class McpServiceSnapshotVO extends BaseResourceVO {

    private String serviceId;

    private Integer versionNumber;

    private String releaseNote;

    private McpServiceReleaseSummary changeSummary;

    /** Display name of the user who published this version; null when the recorded user no longer exists. */
    private String publisherName;

}
