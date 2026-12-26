package com.dati.mcp.domain.service;

import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.JsonUtils;
import com.dati.common.template.CompiledTemplate;
import com.dati.common.template.TemplateParseException;
import com.dati.common.template.TemplateParser;
import com.dati.mcp.domain.model.McpPrompt;
import com.dati.mcp.domain.model.PromptParameter;
import com.dati.mcp.repository.dao.McpPromptDAO;
import com.dati.mcp.repository.mapper.McpPromptMapper;
import com.dati.mcp.repository.po.McpPromptPO;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.service.PermissionService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Service
public class McpPromptService {

    private final McpPromptDAO promptDAO;
    private final TemplateParser templateParser;
    private final PermissionService permissionService;

    public McpPromptService(McpPromptDAO promptDAO,
                            TemplateParser templateParser,
                            PermissionService permissionService) {
        this.promptDAO = promptDAO;
        this.templateParser = templateParser;
        this.permissionService = permissionService;
    }

    @Transactional
    public String createPrompt(String serviceId, McpPrompt prompt) {
        permissionService.requireMcpService(serviceId, Permission.EDIT);
        if (prompt.getName() == null || prompt.getName().isBlank()) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, "name is required");
        }
        if (promptDAO.existsByServiceIdAndName(serviceId, prompt.getName())) {
            throw new DatiException(ErrorCode.MS_PROMPT_NAME_EXISTS, prompt.getName());
        }
        validateContentParams(prompt.getContent(), prompt.getParameters());
        prompt.setServiceId(serviceId);
        McpPromptPO po = McpPromptMapper.toPO(prompt);
        String actor = RequestContext.currentUserId();
        if (actor != null) {
            po.setCreatedBy(actor);
            po.setUpdatedBy(actor);
        }
        return promptDAO.save(po).getId();
    }

    @Transactional
    public void updatePrompt(McpPrompt prompt, Boolean enabled) {
        permissionService.requireMcpService(prompt.getServiceId(), Permission.EDIT);
        McpPromptPO po = promptDAO.findByServiceIdAndId(prompt.getServiceId(), prompt.getId())
            .orElseThrow(() -> new DatiException(ErrorCode.MS_PROMPT_NOT_FOUND, prompt.getId()));
        if (prompt.getName() != null && !po.getName().equals(prompt.getName())
            && promptDAO.existsByServiceIdAndNameAndIdNot(prompt.getServiceId(), prompt.getName(), prompt.getId())) {
            throw new DatiException(ErrorCode.MS_PROMPT_NAME_EXISTS, prompt.getName());
        }

        if (prompt.getContent() != null || prompt.getParameters() != null) {
            String content = prompt.getContent() != null ? prompt.getContent() : po.getContent();
            List<PromptParameter> parameters = prompt.getParameters() != null
                ? prompt.getParameters() : McpPromptMapper.toModel(po).getParameters();
            validateContentParams(content, parameters);
        }
        if (prompt.getName() != null) {
            po.setName(prompt.getName());
        }
        if (prompt.getDescription() != null) {
            po.setDescription(prompt.getDescription());
        }
        if (prompt.getContent() != null) {
            po.setContent(prompt.getContent());
        }
        if (prompt.getParameters() != null) {
            po.setParameters(JsonUtils.toJson(prompt.getParameters()));
        }
        if (enabled != null) {
            po.setEnabled(enabled);
        }
        String actor = RequestContext.currentUserId();
        if (actor != null) {
            po.setUpdatedBy(actor);
        }
        promptDAO.save(po);
    }

    @Transactional
    public void deletePrompt(String serviceId, String promptId) {
        permissionService.requireMcpService(serviceId, Permission.EDIT);
        McpPromptPO po = promptDAO.findByServiceIdAndId(serviceId, promptId)
            .orElseThrow(() -> new DatiException(ErrorCode.MS_PROMPT_NOT_FOUND, promptId));
        promptDAO.delete(po);
    }

    @Transactional(readOnly = true)
    public List<McpPrompt> listPrompts(String serviceId) {
        permissionService.requireMcpService(serviceId, Permission.VIEW);
        return promptDAO.findAllByServiceIdOrderByCreatedAtDesc(serviceId)
            .stream().map(McpPromptMapper::toModel).toList();
    }

    /** 删除该服务全部 Prompt 并以给定列表全量替换（内容来自已发布快照，跳过模板校验） */
    @Transactional
    public void replacePrompts(String serviceId, List<McpPrompt> prompts) {
        promptDAO.deleteAllByServiceId(serviceId);
        // Flush the bulk delete before queuing inserts (see McpToolService.replaceCustomTools).
        promptDAO.flush();
        if (prompts != null && !prompts.isEmpty()) {
            String actor = RequestContext.currentUserId();
            List<McpPromptPO> pos = prompts.stream()
                    .map(McpPromptMapper::toPO)
                    .peek(po -> {
                        if (actor != null) {
                            po.setCreatedBy(actor);
                            po.setUpdatedBy(actor);
                        }
                    })
                    .toList();
            promptDAO.saveAll(pos);
        }
    }

    /** content 模板语法校验 + 参数一致性检查 */
    private void validateContentParams(String content, List<PromptParameter> parameters) {
        if (content == null || content.isBlank()) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, "content is required");
        }

        // 1. Parse template and validate syntax
        CompiledTemplate compiled;
        try {
            compiled = templateParser.parse(content);
        } catch (TemplateParseException e) {
            throw new DatiException(ErrorCode.MS_TEMPLATE_SYNTAX_ERROR, "content", e.getMessage());
        }

        // 2. Extract variable names and check consistency
        Set<String> contentVars = new HashSet<>(compiled.getVariables());
        contentVars.removeAll(SystemVariableResolver.SYSTEM_VARIABLES);
        Set<String> definedParams = extractDefinedParams(parameters);

        // Defined but unused in content
        Set<String> unused = new HashSet<>(definedParams);
        unused.removeAll(contentVars);
        if (!unused.isEmpty()) {
            throw new DatiException(ErrorCode.MS_PROMPT_ARG_MISMATCH,
                "Unused parameter(s) not referenced in content: " + String.join(", ", unused));
        }

        // Undefined in parameters
        Set<String> undefined = new HashSet<>(contentVars);
        undefined.removeAll(definedParams);
        if (!undefined.isEmpty()) {
            throw new DatiException(ErrorCode.MS_PROMPT_ARG_MISMATCH,
                "Unknown parameter(s) in content: " + String.join(", ", undefined));
        }
    }

    private Set<String> extractDefinedParams(List<PromptParameter> parameters) {
        Set<String> names = new HashSet<>();
        if (parameters != null) {
            for (PromptParameter p : parameters) {
                if (p == null || p.getName() == null || p.getName().isBlank()) {
                    throw new DatiException(ErrorCode.MS_PROMPT_ARG_MISMATCH, "Each parameter requires a name");
                }
                if (SystemVariableResolver.isSystemVariable(p.getName())) {
                    throw new DatiException(ErrorCode.MS_PROMPT_ARG_MISMATCH, "Parameter is supplied by the server: " + p.getName());
                }
                if (!names.add(p.getName())) {
                    throw new DatiException(ErrorCode.MS_PROMPT_ARG_MISMATCH, "Duplicate parameter: " + p.getName());
                }
            }
        }
        return names;
    }
}
