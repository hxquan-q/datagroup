package com.dati.mcp.server.pojo;

import com.dati.mcp.domain.model.McpDataScopeAccessMode;
import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.domain.model.McpServiceDataScope;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.util.List;

@Data
public class DataScopeItemVO {

    private String id;
    @NotNull
    private McpDataScopeType scopeType;
    @NotNull
    private String referenceId;
    private String referenceName;
    private McpDataScopeAccessMode accessMode;
    private List<String> allowedSchemas;

    /** The scope this item asks for; id and reference_name are read-only and not part of it. */
    public McpServiceDataScope toScope() {
        McpServiceDataScope scope = new McpServiceDataScope();
        scope.setScopeType(scopeType);
        scope.setReferenceId(referenceId);
        scope.setAccessMode(accessMode);
        scope.setAllowedSchemas(allowedSchemas);
        return scope;
    }

}
