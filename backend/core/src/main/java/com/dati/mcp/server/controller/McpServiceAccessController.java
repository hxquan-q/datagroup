package com.dati.mcp.server.controller;

import com.dati.base.RequestContext;
import com.dati.mcp.domain.service.McpServiceAccessService;
import com.dati.mcp.server.assembler.McpServiceAccessAssembler;
import com.dati.mcp.server.pojo.McpServiceAccessPolicyRequest;
import com.dati.mcp.server.pojo.McpServiceAccessVO;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Access key and caller restrictions of the published endpoint; for editors of the service. */
@RestController
@RequestMapping("/v1/mcp-services/{id}/access")
public class McpServiceAccessController {

    private final McpServiceAccessService accessService;
    private final McpServiceAccessAssembler accessAssembler;

    public McpServiceAccessController(McpServiceAccessService accessService,
                                      McpServiceAccessAssembler accessAssembler) {
        this.accessService = accessService;
        this.accessAssembler = accessAssembler;
    }

    @GetMapping
    public McpServiceAccessVO getAccess(@PathVariable String id) {
        return accessAssembler.toVO(accessService.getAccess(id));
    }

    @PostMapping("/key/rotate")
    public McpServiceAccessVO rotateKey(@PathVariable String id) {
        return accessAssembler.toVO(accessService.rotateKey(id, RequestContext.getUser().getId()));
    }

    @PutMapping("/policy")
    public McpServiceAccessVO updatePolicy(@PathVariable String id,
                                           @Valid @RequestBody McpServiceAccessPolicyRequest request) {
        return accessAssembler.toVO(accessService.updatePolicy(id, request.getIpAllowlist(),
            request.getCallTimeoutSeconds()));
    }
}
