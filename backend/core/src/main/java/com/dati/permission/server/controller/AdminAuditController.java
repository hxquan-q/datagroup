package com.dati.permission.server.controller;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.base.pojo.BasePO;
import com.dati.base.pojo.PageReq;
import com.dati.base.pojo.PageResponse;
import com.dati.permission.domain.model.AdminAuditLog;
import com.dati.permission.domain.model.AuditAction;
import com.dati.permission.domain.model.AuditTargetType;
import com.dati.permission.domain.service.AdminAuditQueryService;
import com.dati.permission.domain.service.PermissionService;
import com.dati.permission.server.pojo.AdminAuditLogVO;
import jakarta.validation.Valid;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;

@RestController
@RequestMapping("/v1/admin-audit-logs")
public class AdminAuditController {

    private final AdminAuditQueryService queryService;
    private final PermissionService permissionService;

    public AdminAuditController(AdminAuditQueryService queryService, PermissionService permissionService) {
        this.queryService = queryService;
        this.permissionService = permissionService;
    }

    @GetMapping
    public PageResponse<AdminAuditLogVO> listAdminAuditLogs(
            @RequestParam(required = false) AuditAction action,
            @RequestParam(name = "target_type", required = false) AuditTargetType targetType,
            @RequestParam(name = "target_id", required = false) String targetId,
            @RequestParam(required = false) String operator,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @Valid PageReq page) {
        permissionService.requireAdmin();
        if (from != null && to != null && from.isAfter(to)) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, "from must not be later than to");
        }
        Pageable pageable = page.toPageRequest()
            .withSort(Sort.by(Sort.Direction.DESC, BasePO.Fields.createdAt)
                .and(Sort.by(Sort.Direction.DESC, BasePO.Fields.id)));
        Page<AdminAuditLog> logs = queryService.search(action, targetType, targetId, operator, keyword, from, to,
            pageable);
        return PageResponse.of(logs.map(AdminAuditController::toVO));
    }

    private static AdminAuditLogVO toVO(AdminAuditLog log) {
        AdminAuditLogVO vo = new AdminAuditLogVO();
        vo.setId(log.getId());
        vo.setCreatedAt(log.getCreatedAt());
        vo.setTargetType(log.getTargetType());
        vo.setTargetId(log.getTargetId());
        vo.setTargetKey(log.getTargetKey());
        vo.setAction(log.getAction());
        vo.setOldValue(log.getOldValue());
        vo.setNewValue(log.getNewValue());
        vo.setOperatorId(log.getOperatorId());
        vo.setOperatorName(log.getOperatorName());
        vo.setClientIp(log.getClientIp());
        vo.setPeerIp(log.getPeerIp());
        return vo;
    }
}
