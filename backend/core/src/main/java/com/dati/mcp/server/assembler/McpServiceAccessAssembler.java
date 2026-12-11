package com.dati.mcp.server.assembler;

import com.dati.auth.authentication.User;
import com.dati.auth.domain.service.UserService;
import com.dati.auth.server.pojo.UserBriefVO;
import com.dati.mcp.domain.model.McpServiceAccess;
import com.dati.mcp.server.pojo.McpServiceAccessVO;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class McpServiceAccessAssembler {

    private final UserService userService;

    public McpServiceAccessAssembler(UserService userService) {
        this.userService = userService;
    }

    public McpServiceAccessVO toVO(McpServiceAccess access) {
        McpServiceAccessVO vo = new McpServiceAccessVO();
        vo.setAccessKey(access.accessKey());
        vo.setAccessKeyRotatedAt(access.accessKeyRotatedAt());
        vo.setAccessKeyRotatedBy(user(access.accessKeyRotatedBy()));
        vo.setIpAllowlist(access.ipAllowlist());
        vo.setCallTimeoutSeconds(access.callTimeoutSeconds());
        vo.setLastInvokedAt(access.lastInvokedAt());
        vo.setLastInvokedIp(access.lastInvokedIp());
        return vo;
    }

    /** The user's id with name and display name when the account still exists; null without an id. */
    private UserBriefVO user(String id) {
        if (id == null) {
            return null;
        }
        UserBriefVO brief = new UserBriefVO();
        brief.setId(id);
        User user = userService.getUserMap(List.of(id)).get(id);
        if (user != null) {
            brief.setName(user.getName());
            brief.setDisplayName(user.getDisplayName());
        }
        return brief;
    }
}
