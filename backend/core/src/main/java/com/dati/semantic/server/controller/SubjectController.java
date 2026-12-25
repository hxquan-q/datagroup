package com.dati.semantic.server.controller;

import com.dati.base.pojo.IdResponse;
import com.dati.base.pojo.PageReq;
import com.dati.base.pojo.PageResponse;
import com.dati.datasource.server.assembler.TableAssembler;
import com.dati.datasource.server.pojo.TableInfoVO;
import com.dati.mcp.domain.service.McpServiceService;
import com.dati.mcp.server.assembler.McpServiceAssembler;
import com.dati.mcp.server.pojo.McpServiceVO;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.model.Subject;
import com.dati.semantic.domain.service.SubjectService;
import com.dati.semantic.server.assembler.SubjectAssembler;
import com.dati.semantic.server.pojo.request.AddTableToSubjectRequest;
import com.dati.semantic.server.pojo.request.CreateSubjectRequest;
import com.dati.semantic.server.pojo.request.UpdateSubjectRequest;
import com.dati.semantic.server.pojo.vo.SubjectAvailableTableVO;
import com.dati.semantic.server.pojo.vo.SubjectVO;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.Valid;

import java.util.List;

@RestController
@RequestMapping("/v1/subjects")
@RequiredArgsConstructor
public class SubjectController {

    private final SubjectService subjectService;
    private final SubjectAssembler subjectAssembler;
    private final TableAssembler tableAssembler;
    private final McpServiceService mcpServiceService;
    private final McpServiceAssembler mcpServiceAssembler;
    private final PermissionService permissionService;

    @PostMapping
    public IdResponse createSubject(@Valid @RequestBody CreateSubjectRequest request) {
        Subject subject = new Subject();
        subject.setName(request.getName());
        subject.setDescription(request.getDescription());
        subject.setDatasourceId(request.getDatasourceId());
        subject.setAliases(request.getAliases());
        subjectAssembler.fillUsersFromRequest(subject);
        return new IdResponse(subjectService.createSubject(subject).getId());
    }

    @PutMapping("/{id}")
    public IdResponse updateSubject(@PathVariable String id, @Valid @RequestBody UpdateSubjectRequest request) {
        Subject subject = new Subject();
        subject.setName(request.getName());
        subject.setDescription(request.getDescription());
        subject.setAliases(request.getAliases());
        subjectAssembler.fillUpdateUserFromRequest(subject);
        subjectService.updateSubject(id, subject);
        return new IdResponse(id);
    }

    @DeleteMapping("/{id}")
    public IdResponse deleteSubject(@PathVariable String id) {
        subjectService.deleteSubject(id);
        return new IdResponse(id);
    }

    @GetMapping("/{id}")
    public SubjectVO getSubject(@PathVariable String id) {
        return subjectAssembler.toVO(subjectService.getSubjectById(id));
    }

    @GetMapping("/{id}/tables")
    public PageResponse<TableInfoVO> getSubjectTables(
            @PathVariable String id,
            @Valid PageReq pageReq,
            @RequestParam(required = false) String keyword) {
        Sort sortBy = Sort.by(Sort.Direction.DESC, "updatedAt");
        return tableAssembler.toPageResponse(
                subjectService.getTablesBySubjectId(id, keyword, pageReq.toPageRequest().withSort(sortBy)));
    }

    @GetMapping("/{id}/available-tables")
    public List<SubjectAvailableTableVO> getAvailableTables(
            @PathVariable String id,
            @RequestParam String schema) {
        return subjectService.getAvailableTables(id, schema);
    }

    @GetMapping("/{id}/published-services")
    public List<McpServiceVO> getPublishedServices(@PathVariable String id) {
        permissionService.requireAdmin();
        return mcpServiceService.listPublishedServicesBySubject(id).stream()
                .map(mcpServiceAssembler::toMcpServiceVO)
                .toList();
    }

    @PostMapping("/{id}/tables")
    public IdResponse addTableToSubject(@PathVariable String id, @Valid @RequestBody AddTableToSubjectRequest request) {
        subjectService.addTableToSubject(id, request.getTableId());
        return new IdResponse(request.getTableId());
    }

    @DeleteMapping("/{id}/tables/{tableId}")
    public IdResponse removeTableFromSubject(@PathVariable String id, @PathVariable String tableId) {
        subjectService.removeTableFromSubject(id, tableId);
        return new IdResponse(tableId);
    }

    @GetMapping
    public PageResponse<SubjectVO> getSubjects(@Valid PageReq pageReq, @RequestParam(required = false) String keyword) {
        Sort sortBy = Sort.by(Sort.Direction.DESC, "updatedAt");
        return subjectAssembler.toPageResponse(
                subjectService.getSubjects(keyword, pageReq.toPageRequest().withSort(sortBy)));
    }
}
