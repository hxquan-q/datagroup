package com.dati.mcp.server.assembler;

import com.dati.auth.domain.service.UserService;
import com.dati.mcp.domain.model.McpService;
import com.dati.mcp.domain.model.McpServiceStatus;
import com.dati.mcp.domain.service.McpToolService;
import com.dati.mcp.server.pojo.McpServiceVO;
import com.dati.system.domain.service.NetworkAccessService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class McpServiceAssemblerTest {

    private McpServiceAssembler assembler;

    @Mock
    private McpToolService mcpToolService;

    @Mock
    private UserService userService;

    @Mock
    private NetworkAccessService networkAccess;

    @BeforeEach
    void setUp() {
        assembler = new McpServiceAssembler(mcpToolService, networkAccess);
        ReflectionTestUtils.setField(assembler, "userService", userService);
        lenient().when(userService.getUserMap(any())).thenReturn(Map.of());
        lenient().when(mcpToolService.countToolsByServiceId(anyString())).thenReturn(3L);
    }

    @Test
    @DisplayName("Snapshot list exposes the publisher name and release summary")
    void toSnapshotVOs_fillsPublisherNameAndSummary() {
        var alice = new com.dati.auth.authentication.User();
        alice.setId("user-1");
        alice.setName("alice");
        alice.setDisplayName("Alice");
        when(userService.getUserMap(any())).thenReturn(Map.of("user-1", alice));
        var snapshot = new com.dati.mcp.domain.model.McpServiceSnapshot();
        snapshot.setId("snap-1");
        snapshot.setServiceId("svc-1");
        snapshot.setVersionNumber(1);
        snapshot.setCreatedBy("user-1");
        snapshot.setUpdatedBy("user-1");
        snapshot.setChangeSummary(com.dati.mcp.domain.model.McpServiceReleaseSummary.initial());

        var vos = assembler.toSnapshotVOs(List.of(snapshot));

        assertThat(vos).singleElement().satisfies(vo -> {
            assertThat(vo.getPublisherName()).isEqualTo("Alice");
            assertThat(vo.getCreatedUserName()).isEqualTo("Alice");
            assertThat(vo.getChangeSummary().firstRelease()).isTrue();
            assertThat(vo.getChangeSummary().items()).isEmpty();
        });
    }

    private McpService buildService() {
        McpService service = new McpService();
        service.setId("svc-1");
        service.setName("Test Service");
        service.setDescription("desc");
        service.setCode("test-service");
        service.setStatus(McpServiceStatus.DRAFT);
        return service;
    }

    @Test
    @DisplayName("Endpoint path - configured base URL returns full URL")
    void endpointPath_withBaseUrlConfigured_shouldReturnFullUrl() {
        ReflectionTestUtils.setField(assembler, "endpointBaseUrl", "https://mcp.example.com");

        McpServiceVO vo = assembler.toMcpServiceVO(buildService());

        assertThat(vo.getEndpointPath()).isEqualTo("https://mcp.example.com/test-service/mcp");
    }

    @Test
    @DisplayName("Endpoint path - base URL trailing slash is stripped")
    void endpointPath_withTrailingSlashBaseUrl_shouldNotDuplicateSlash() {
        ReflectionTestUtils.setField(assembler, "endpointBaseUrl", "https://mcp.example.com/");

        McpServiceVO vo = assembler.toMcpServiceVO(buildService());

        assertThat(vo.getEndpointPath()).isEqualTo("https://mcp.example.com/test-service/mcp");
    }

    @Test
    @DisplayName("Endpoint path - no base URL returns relative path")
    void endpointPath_withoutBaseUrl_shouldReturnRelativePath() {
        McpServiceVO vo = assembler.toMcpServiceVO(buildService());

        assertThat(vo.getEndpointPath()).isEqualTo("/test-service/mcp");
    }

    @Test
    void endpointPathUsesRuntimeSettingForListAndDetail() {
        ReflectionTestUtils.setField(assembler, "endpointBaseUrl", "http://localhost:8085");
        when(networkAccess.publicBaseUrl()).thenReturn("https://mcp.example.com");

        assertThat(assembler.toMcpServiceVO(buildService()).getEndpointPath())
                .isEqualTo("https://mcp.example.com/test-service/mcp");
        assertThat(assembler.toPageResponse(new PageImpl<>(List.of(buildService()))).getData())
                .extracting(McpServiceVO::getEndpointPath).containsExactly("https://mcp.example.com/test-service/mcp");
    }
}
