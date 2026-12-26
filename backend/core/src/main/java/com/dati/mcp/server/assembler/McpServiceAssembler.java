package com.dati.mcp.server.assembler;

import com.dati.base.BaseAssembler;
import com.dati.base.pojo.PageResponse;
import com.dati.mcp.domain.model.McpService;
import com.dati.mcp.domain.model.McpServiceSnapshot;
import com.dati.mcp.domain.service.McpToolService;
import com.dati.mcp.server.pojo.McpServiceSnapshotVO;
import com.dati.mcp.server.pojo.McpServiceVO;
import com.dati.system.domain.service.NetworkAccessService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.stream.Collectors;

@Component
public class McpServiceAssembler extends BaseAssembler {

    private final McpToolService mcpToolService;
    private final NetworkAccessService networkAccess;

    /** MCP endpoint 基础 URL（如 https://mcp.example.com），空则返回相对路径 /{code}/mcp */
    @Value("${dati.mcp.endpoint-base-url:}")
    private String endpointBaseUrl;

    public McpServiceAssembler(McpToolService mcpToolService, NetworkAccessService networkAccess) {
        this.mcpToolService = mcpToolService;
        this.networkAccess = networkAccess;
    }

    /** Snapshot list VO: metadata only (version, release note, summary, publisher and time), never the content. */
    public McpServiceSnapshotVO toSnapshotVO(McpServiceSnapshot snapshot) {
        return toSnapshotVOs(List.of(snapshot)).getFirst();
    }

    public List<McpServiceSnapshotVO> toSnapshotVOs(List<McpServiceSnapshot> snapshots) {
        List<McpServiceSnapshotVO> vos = snapshots.stream().map(this::mapSnapshot).toList();
        List<McpServiceSnapshotVO> withActor = vos.stream()
                .filter(vo -> vo.getCreatedBy() != null || vo.getUpdatedBy() != null)
                .toList();
        if (!withActor.isEmpty()) {
            super.fillUserInfo(withActor);
        }
        vos.forEach(vo -> vo.setPublisherName(
                vo.getCreatedUserName() != null ? vo.getCreatedUserName() : vo.getUpdatedUserName()));
        return vos;
    }

    private McpServiceSnapshotVO mapSnapshot(McpServiceSnapshot snapshot) {
        McpServiceSnapshotVO vo = new McpServiceSnapshotVO();
        super.copyBaseInfo(snapshot, vo);
        vo.setServiceId(snapshot.getServiceId());
        vo.setVersionNumber(snapshot.getVersionNumber());
        vo.setReleaseNote(snapshot.getReleaseNote());
        vo.setChangeSummary(snapshot.getChangeSummary());
        return vo;
    }

    public McpServiceVO toMcpServiceVO(McpService service) {
        McpServiceVO vo = mapFields(service, effectiveBaseUrl());
        super.fillUserInfo(List.of(vo));
        return vo;
    }

    public PageResponse<McpServiceVO> toPageResponse(Page<McpService> page) {
        String base = effectiveBaseUrl();
        List<McpServiceVO> vos = page.getContent().stream()
                .map(service -> mapFields(service, base))
                .collect(Collectors.toList());
        super.fillUserInfo(vos);
        return PageResponse.of(new PageImpl<>(vos, page.getPageable(), page.getTotalElements()));
    }

    private McpServiceVO mapFields(McpService service, String base) {
        McpServiceVO vo = new McpServiceVO();
        super.copyBaseInfo(service, vo);
        vo.setCode(service.getCode());
        vo.setStatus(service.getStatus() != null ? service.getStatus().name() : null);
        vo.setEndpointPath(endpointPath(base, service.getCode()));
        vo.setToolCount((int) mcpToolService.countToolsByServiceId(service.getId()));
        vo.setActiveVersionNumber(service.getActiveVersionNumber());
        vo.setActiveVersionId(service.getActiveVersionId());
        return vo;
    }

    /** The URL MCP clients call for the service with this code. */
    public String endpointPath(String code) {
        return endpointPath(effectiveBaseUrl(), code);
    }

    private static String endpointPath(String base, String code) {
        return base + "/" + code + "/mcp";
    }

    private String effectiveBaseUrl() {
        String configured = networkAccess.publicBaseUrl();
        if (configured != null) {
            return configured;
        }
        String base = endpointBaseUrl == null ? "" : endpointBaseUrl.trim();
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        return base;
    }

}
