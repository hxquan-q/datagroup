package com.dati.system.server.controller;

import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.permission.domain.service.PermissionService;
import com.dati.system.domain.service.McpConnectivityProbe;
import com.dati.system.domain.service.NetworkAccessService;
import com.dati.system.domain.service.NetworkAccessService.AccessScope;
import com.dati.system.domain.service.NetworkAccessService.Settings;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1/system/network-access")
public class NetworkAccessController {
    public record AdminAccess(boolean admin) {}
    public record SettingsRequest(String publicBaseUrl, AccessScope accessScope) {}

    private final NetworkAccessService settings;
    private final McpConnectivityProbe probe;
    private final PermissionService permissionService;

    public NetworkAccessController(NetworkAccessService settings, McpConnectivityProbe probe,
                                   PermissionService permissionService) {
        this.settings = settings;
        this.probe = probe;
        this.permissionService = permissionService;
    }

    @GetMapping("/access")
    public AdminAccess access() {
        var user = RequestContext.getUser();
        return new AdminAccess(user != null && permissionService.isAdmin(user.getName()));
    }

    @GetMapping
    public Settings get() {
        requireAdmin();
        return settings.get();
    }

    @PutMapping
    public Settings save(@RequestBody SettingsRequest request) {
        requireAdmin();
        return settings.save(request.publicBaseUrl(), request.accessScope());
    }

    @PostMapping("/check/{code}")
    public McpConnectivityProbe.Result check(@PathVariable String code) {
        requireAdmin();
        return probe.check(code);
    }

    private void requireAdmin() {
        if (!access().admin()) {
            throw new DatiException(ErrorCode.PERMISSION_DENIED);
        }
    }
}
