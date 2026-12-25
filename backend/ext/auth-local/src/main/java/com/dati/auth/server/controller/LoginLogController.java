package com.dati.auth.server.controller;

import com.dati.auth.domain.model.LoginResult;
import com.dati.auth.repository.dao.LoginLogRepository;
import com.dati.auth.repository.po.LoginLogPO;
import com.dati.auth.server.pojo.LoginLogVO;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.base.pojo.BasePO;
import com.dati.base.pojo.PageReq;
import com.dati.base.pojo.PageResponse;
import com.dati.permission.domain.service.PermissionService;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Admin-only list of recorded login attempts, newest first. */
@RestController
@RequestMapping("/v1/login-logs")
@Tag(name = "login-log-controller")
public class LoginLogController {

    private static final char LIKE_ESCAPE = '!';

    private final LoginLogRepository loginLogRepository;
    private final PermissionService permissionService;

    public LoginLogController(LoginLogRepository loginLogRepository, PermissionService permissionService) {
        this.loginLogRepository = loginLogRepository;
        this.permissionService = permissionService;
    }

    @GetMapping
    public PageResponse<LoginLogVO> list(@RequestParam(required = false) String keyword,
                                         @RequestParam(required = false) LoginResult result,
                                         @RequestParam(required = false)
                                         @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
                                         @RequestParam(required = false)
                                         @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
                                         @Valid PageReq page) {
        permissionService.requireAdmin();
        if (from != null && to != null && !from.isBefore(to)) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, "from must be earlier than to");
        }
        Pageable pageable = page.toPageRequest().withSort(Sort.by(Sort.Direction.DESC, "createdAt"));
        Page<LoginLogPO> logs = loginLogRepository.findAll(where(keyword, result, from, to), pageable);
        return PageResponse.of(logs.map(LoginLogController::toVO));
    }

    private static Specification<LoginLogPO> where(String keyword, LoginResult result, Instant from, Instant to) {
        List<Specification<LoginLogPO>> conditions = new ArrayList<>();
        String pattern = like(keyword);
        if (pattern != null) {
            conditions.add((root, query, cb) -> cb.like(
                    cb.lower(root.get(LoginLogPO.Fields.loginName)), pattern, LIKE_ESCAPE));
        }
        if (result != null) {
            conditions.add((root, query, cb) -> cb.equal(root.get(LoginLogPO.Fields.result), result));
        }
        if (from != null) {
            conditions.add((root, query, cb) ->
                    cb.greaterThanOrEqualTo(root.get(BasePO.Fields.createdAt), from));
        }
        if (to != null) {
            conditions.add((root, query, cb) ->
                    cb.lessThanOrEqualTo(root.get(BasePO.Fields.createdAt), to));
        }
        return Specification.allOf(conditions);
    }

    /** Case-insensitive substring pattern with literal wildcards escaped; null when keyword is blank. */
    private static String like(String keyword) {
        if (keyword == null || keyword.isBlank()) {
            return null;
        }
        String escaped = keyword.strip().toLowerCase(Locale.ROOT)
                .replace("!", "!!")
                .replace("%", "!%")
                .replace("_", "!_");
        return "%" + escaped + "%";
    }

    private static LoginLogVO toVO(LoginLogPO po) {
        LoginLogVO vo = new LoginLogVO();
        vo.setId(po.getId());
        vo.setLoginName(po.getLoginName());
        vo.setUserId(po.getUserId());
        vo.setResult(po.getResult());
        vo.setClientIp(po.getClientIp());
        vo.setPeerIp(po.getPeerIp());
        vo.setUserAgent(po.getUserAgent());
        vo.setCreatedAt(po.getCreatedAt());
        return vo;
    }
}
