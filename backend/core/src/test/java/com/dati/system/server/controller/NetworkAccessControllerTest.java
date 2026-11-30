package com.dati.system.server.controller;

import com.dati.auth.authentication.User;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.permission.domain.service.PermissionService;
import com.dati.system.domain.service.McpConnectivityProbe;
import com.dati.system.domain.service.NetworkAccessService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class NetworkAccessControllerTest {
    private final NetworkAccessService settings = mock(NetworkAccessService.class);
    private final McpConnectivityProbe probe = mock(McpConnectivityProbe.class);
    private final NetworkAccessController controller =
            new NetworkAccessController(settings, probe, mock(PermissionService.class));

    @AfterEach
    void clearUser() {
        RequestContext.clear();
    }

    @Test
    void rejectsNonAdminBeforeReadingWritingOrProbing() {
        User user = new User();
        user.setName("viewer");
        RequestContext.setUser(user);

        assertThatThrownBy(controller::get).isInstanceOf(DatiException.class);
        assertThatThrownBy(() -> controller.save(new NetworkAccessController.SettingsRequest(
                "https://mcp.example.com", NetworkAccessService.AccessScope.PUBLIC))).isInstanceOf(DatiException.class);
        assertThatThrownBy(() -> controller.check("published-service")).isInstanceOf(DatiException.class);
        verifyNoInteractions(settings, probe);
    }
}
