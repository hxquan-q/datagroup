package com.dati.system.server.controller;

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
    public record SettingsRequest(String publicBaseUrl, AccessScope accessScope) {}

    private final NetworkAccessService settings;
    private final McpConnectivityProbe probe;

    public NetworkAccessController(NetworkAccessService settings, McpConnectivityProbe probe) {
        this.settings = settings;
        this.probe = probe;
    }

    @GetMapping
    public Settings get() {
        return settings.get();
    }

    @PutMapping
    public Settings save(@RequestBody SettingsRequest request) {
        return settings.save(request.publicBaseUrl(), request.accessScope());
    }

    @PostMapping("/check/{code}")
    public McpConnectivityProbe.Result check(@PathVariable String code) {
        return probe.check(code);
    }
}
