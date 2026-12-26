package com.dati.mcp.server.pojo;

import com.dati.mcp.domain.model.McpChangeAction;
import com.dati.mcp.domain.model.McpChangeObjectType;
import lombok.Data;

import java.time.Instant;
import java.util.Map;

/** One object that differs between the published version and the draft. */
@Data
public class McpServiceChangeVO {

    private McpChangeObjectType objectType;

    private String objectName;

    private McpChangeAction action;

    /** Id of the user recorded on the object's current record; null when the object is deleted or predates audit filling. */
    private String modifiedBy;

    private String modifiedByName;

    private Instant modifiedAt;

    /** Object fields before the change; null for an added object. */
    private Map<String, Object> before;

    /** Object fields after the change; null for a deleted object. */
    private Map<String, Object> after;
}
