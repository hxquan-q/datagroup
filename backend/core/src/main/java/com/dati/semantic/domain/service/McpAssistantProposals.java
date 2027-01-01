package com.dati.semantic.domain.service;

import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.base.pojo.BasePO;
import com.dati.common.HashUtils;
import com.dati.common.JsonUtils;
import com.dati.datasource.repository.dao.DataSourceDAO;
import com.dati.datasource.repository.po.DataSourcePO;
import com.dati.mcp.domain.model.McpDataScopeAccessMode;
import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.domain.model.McpService;
import com.dati.mcp.domain.model.McpServiceDataScope;
import com.dati.mcp.domain.model.McpServiceStatus;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.service.McpServiceDataScopeService;
import com.dati.mcp.domain.service.McpServicePublishService;
import com.dati.mcp.domain.service.McpServiceService;
import com.dati.mcp.domain.service.McpToolService;
import com.dati.mcp.repository.dao.McpServiceDAO;
import com.dati.mcp.repository.po.McpServicePO;
import com.dati.mcp.server.assembler.McpServiceAssembler;
import com.dati.mcp.server.pojo.DataScopeItemVO;
import com.dati.mcp.server.pojo.McpServiceCreateRequest;
import com.dati.mcp.server.pojo.McpServiceDiffVO;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.service.AssistantChatService.Proposal;
import com.dati.semantic.repository.dao.SubjectDAO;
import com.dati.semantic.repository.po.SubjectPO;
import jakarta.validation.Valid;
import jakarta.validation.Validator;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Delivers data as MCP services: creates a service over subjects and data sources, replaces its scope, switches its
 * prebuilt tools, publishes its draft, and takes it offline or back online. Write tools are only ever switched off
 * here. Payloads are checked as the MCP service API checks its requests, so a bad draft fails with the same error
 * code a request to that API would.
 */
@Service
public class McpAssistantProposals implements AssistantProposalHandler {

    private static final Map<String, String> DOCS = Map.of(
        "mcp_service_create", "target_id='mcp_services', payload={code,name,description,data_scopes:[{scope_type:"
            + "SUBJECT|DATA_SOURCE,reference_id,access_mode:IMPORTED_TABLES|SCHEMA_SCOPE,allowed_schemas}]}; "
            + "access_mode and allowed_schemas only for DATA_SOURCE",
        "mcp_scope_update", "target_id=service_id, payload={data_scopes} replacing the whole scope",
        "mcp_tool_toggle", "target_id=service_id, payload={tool_type,enabled}; prebuilt tools only, write tools "
            + "can only be disabled",
        "mcp_publish", "target_id=service_id, payload={release_note}; check inspect_mcp_service first",
        "mcp_service_disable", "target_id=service_id; takes a published service offline",
        "mcp_service_enable", "target_id=service_id; brings a disabled service back online");
    private static final int MAX_SERVICES = 50;
    /** Length of the snapshot's release note column. */
    private static final int RELEASE_NOTE_LENGTH = 500;
    private static final String ENABLED = "enabled";
    private static final String DISABLED = "disabled";

    /** The status a status kind starts from and the status it leaves the service in. */
    private record Transition(McpServiceStatus from, McpServiceStatus to) {}

    private static final Map<String, Transition> TRANSITIONS = Map.of(
        "mcp_service_disable", new Transition(McpServiceStatus.PUBLISHED, McpServiceStatus.DISABLED),
        "mcp_service_enable", new Transition(McpServiceStatus.DISABLED, McpServiceStatus.PUBLISHED));

    /** The mcp_scope_update payload; its data_scopes are constrained like those of the service create request. */
    public record ScopeUpdate(@NotEmpty @Valid List<@NotNull DataScopeItemVO> dataScopes) {}

    private final McpServiceDAO serviceDAO;
    private final SubjectDAO subjectDAO;
    private final DataSourceDAO dataSourceDAO;
    private final McpServiceService services;
    private final McpServiceDataScopeService dataScopes;
    private final McpServicePublishService publisher;
    private final McpToolService tools;
    private final McpServiceAssembler assembler;
    private final PermissionService permissionService;
    private final Validator validator;

    public McpAssistantProposals(McpServiceDAO serviceDAO, SubjectDAO subjectDAO, DataSourceDAO dataSourceDAO,
                                 McpServiceService services, McpServiceDataScopeService dataScopes,
                                 McpServicePublishService publisher, McpToolService tools,
                                 McpServiceAssembler assembler, PermissionService permissionService,
                                 Validator validator) {
        this.serviceDAO = serviceDAO;
        this.subjectDAO = subjectDAO;
        this.dataSourceDAO = dataSourceDAO;
        this.services = services;
        this.dataScopes = dataScopes;
        this.publisher = publisher;
        this.tools = tools;
        this.assembler = assembler;
        this.permissionService = permissionService;
        this.validator = validator;
    }

    @Override
    public Set<String> kinds() {
        return DOCS.keySet();
    }

    @Override
    public String describe(String kind) {
        return DOCS.get(kind);
    }

    @Override
    public Proposal propose(String kind, String targetId, JsonNode payload, String reason) {
        if ("mcp_service_create".equals(kind)) {
            McpServiceCreateRequest request = request(payload, McpServiceCreateRequest.class);
            McpService service = new McpService();
            service.setCode(request.getCode());
            service.setName(request.getName());
            service.setDescription(request.getDescription());
            List<McpServiceDataScope> scopes = request.getDataScopes().stream().map(DataScopeItemVO::toScope).toList();
            services.validateNewService(service, scopes);
            Map<String, Object> spec = new LinkedHashMap<>();
            spec.put("code", request.getCode());
            spec.put("name", request.getName());
            spec.put("description", Objects.requireNonNullElse(request.getDescription(), ""));
            spec.putAll(scopeSpec(scopes));
            return new Proposal(kind, "mcp_services", request.getName(), "create", "", JsonUtils.toJson(spec), reason,
                "new");
        }
        McpServicePO service = serviceDAO.findById(targetId)
            .orElseThrow(() -> new DatiException(ErrorCode.MS_SERVICE_NOT_FOUND, targetId));
        permissionService.requireMcpService(service, Permission.EDIT);
        return switch (kind) {
            case "mcp_scope_update" -> {
                List<McpServiceDataScope> scopes = request(payload, ScopeUpdate.class).dataScopes().stream()
                    .map(DataScopeItemVO::toScope).toList();
                services.validateScopes(scopes);
                List<McpServiceDataScope> current = dataScopes.getDataScope(targetId);
                if (refs(scopes).equals(refs(current))) {
                    throw invalid("the service already has exactly this data scope");
                }
                yield new Proposal(kind, targetId, service.getName(), "scopes", JsonUtils.toJson(currentScopes(current)),
                    JsonUtils.toJson(scopeSpec(scopes)), reason, scopeVersion(current));
            }
            case "mcp_tool_toggle" -> {
                McpToolType type = prebuiltType(payload.path("tool_type").asText(""));
                JsonNode enabled = payload.path("enabled");
                if (!enabled.isBoolean()) {
                    throw invalid("enabled must be true or false");
                }
                if (enabled.asBoolean() && type.isGovernanceOnly()) {
                    throw invalid("write tools can only be enabled on the service's tools page");
                }
                String state = toolState(targetId, type);
                String wanted = enabled.asBoolean() ? ENABLED : DISABLED;
                if (state.equals(wanted)) {
                    throw invalid(type.getToolName() + " is already " + state);
                }
                // The tool type rides in the version: it names the tool, and its state is the value compared.
                yield new Proposal(kind, targetId, service.getName() + " / " + type.getToolName(), "tool_state", state,
                    wanted, reason, type.name());
            }
            case "mcp_publish" -> {
                String note = payload.path("release_note").asText("").trim();
                if (note.length() > RELEASE_NOTE_LENGTH) {
                    throw invalid("release_note must be at most " + RELEASE_NOTE_LENGTH + " characters");
                }
                var preview = publisher.previewPublish(targetId);
                if (!preview.blockers().isEmpty()) {
                    throw new DatiException(ErrorCode.MS_SERVICE_VALIDATION_FAILED, preview.blockers().stream()
                        .map(SubjectPublishGate.Issue::message).collect(Collectors.joining("; ")));
                }
                McpServiceDiffVO diff = publisher.getDiff(targetId);
                if (!diff.isHasChanges()) {
                    throw invalid("nothing to publish: the draft matches the active version v" + diff.getActiveVersionNumber());
                }
                Map<String, Object> spec = new LinkedHashMap<>();
                spec.put("release_note", note);
                spec.put("changes", modifiedComponents(diff));
                spec.put("warnings", preview.warnings().stream().map(SubjectPublishGate.Issue::message).toList());
                yield new Proposal(kind, targetId, service.getName(), "publish", JsonUtils.toJson(publishState(diff)),
                    JsonUtils.toJson(spec), reason, preview.draftVersion());
            }
            case "mcp_service_disable", "mcp_service_enable" -> {
                Transition transition = TRANSITIONS.get(kind);
                if (service.getStatus() != transition.from()) {
                    throw new DatiException(ErrorCode.MS_SERVICE_STATUS_INVALID, "only a " + transition.from()
                        + " service can become " + transition.to() + ", this one is " + service.getStatus());
                }
                yield new Proposal(kind, targetId, service.getName(), "status", service.getStatus().name(),
                    transition.to().name(), reason, "");
            }
            default -> throw invalid("unsupported kind " + kind);
        };
    }

    @Override
    public Current current(Proposal proposal) {
        String id = proposal.targetId();
        return switch (proposal.kind()) {
            case "mcp_scope_update" -> {
                List<McpServiceDataScope> current = dataScopes.getDataScope(id);
                yield new Current(scopeVersion(current), JsonUtils.toJson(currentScopes(current)));
            }
            case "mcp_tool_toggle" -> new Current(proposal.objectVersion(),
                toolState(id, McpToolType.valueOf(proposal.objectVersion())));
            case "mcp_publish" -> new Current(publisher.previewPublish(id).draftVersion(),
                JsonUtils.toJson(publishState(publisher.getDiff(id))));
            case "mcp_service_disable", "mcp_service_enable" -> new Current("", serviceDAO.findById(id)
                .orElseThrow(() -> new DatiException(ErrorCode.MS_SERVICE_NOT_FOUND, id)).getStatus().name());
            default -> null;
        };
    }

    @Override
    public String apply(Proposal proposal, String secret) {
        String id = proposal.targetId();
        switch (proposal.kind()) {
            case "mcp_service_create" -> {
                JsonNode spec = JsonUtils.parseJson(proposal.proposedValue());
                McpService service = new McpService();
                service.setCode(spec.path("code").asText());
                service.setName(spec.path("name").asText());
                String description = spec.path("description").asText("");
                service.setDescription(description.isEmpty() ? null : description);
                service.setCreatedBy(RequestContext.currentUserId());
                service.setUpdatedBy(RequestContext.currentUserId());
                return services.createMcpService(service, scopes(spec));
            }
            case "mcp_scope_update" -> {
                List<McpServiceDataScope> scopes = scopes(JsonUtils.parseJson(proposal.proposedValue()));
                scopes.forEach(scope -> scope.setServiceId(id));
                dataScopes.saveDataScope(id, scopes);
            }
            case "mcp_tool_toggle" -> tools.updatePrebuiltTool(id, McpToolType.valueOf(proposal.objectVersion()), null,
                ENABLED.equals(proposal.proposedValue()));
            case "mcp_publish" -> {
                String note = JsonUtils.parseJson(proposal.proposedValue()).path("release_note").asText("");
                var published = publisher.publish(id, note.isEmpty() ? null : note);
                return published == null ? null : published.getId();
            }
            case "mcp_service_disable" -> publisher.disable(id);
            case "mcp_service_enable" -> publisher.enable(id);
            default -> throw invalid("unsupported kind " + proposal.kind());
        }
        return null;
    }

    /** MCP services the user can view, newest first, with how many of their tools are enabled. */
    Map<String, Object> listServices(String keyword) {
        var page = services.listMcpServices(keyword.isBlank() ? null : keyword.trim(), null, null,
            PageRequest.of(0, MAX_SERVICES, Sort.by(Sort.Direction.DESC, BasePO.Fields.createdAt)));
        List<Map<String, Object>> rows = new ArrayList<>();
        for (McpService service : page.getContent()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", service.getId());
            row.put("code", service.getCode());
            row.put("name", service.getName());
            row.put("status", service.getStatus().name());
            row.put("active_version_number", service.getActiveVersionNumber());
            row.put("editable", permissionService.canMcpService(service.getId(), Permission.EDIT));
            var serviceTools = tools.listTools(service.getId());
            row.put("enabled_tools", serviceTools.prebuilt().stream().filter(tool -> tool.isEnabled()).count()
                + serviceTools.custom().stream().filter(tool -> tool.isEnabled()).count());
            rows.add(row);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("services", rows);
        result.put("truncated", page.getTotalElements() > rows.size());
        return result;
    }

    /** A service the user can view: its endpoint, scope, tools, unpublished changes, and what publishing would meet. */
    Map<String, Object> inspectService(String serviceId) {
        McpService service = services.getMcpService(serviceId);
        var serviceTools = tools.listTools(serviceId);
        McpServiceDiffVO diff = publisher.getDiff(serviceId);
        var preview = publisher.previewPublish(serviceId);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", service.getId());
        result.put("code", service.getCode());
        result.put("name", service.getName());
        result.put("description", Objects.requireNonNullElse(service.getDescription(), ""));
        result.put("status", service.getStatus().name());
        result.put("endpoint_path", assembler.endpointPath(service.getCode()));
        result.put("active_version_id", service.getActiveVersionId());
        result.put("active_version_number", service.getActiveVersionNumber());
        result.put("scopes", dataScopes.getDataScope(serviceId).stream().map(scope -> {
            Map<String, Object> item = ref(scope);
            item.put("name", referenceName(scope));
            return item;
        }).toList());
        result.put("tools", serviceTools.prebuilt().stream().map(tool -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("type", tool.getToolType().name());
            item.put("name", tool.getToolType().getToolName());
            item.put("enabled", tool.isEnabled());
            item.put("write", tool.getToolType().isGovernanceOnly());
            return item;
        }).toList());
        result.put("custom_tools", serviceTools.custom().size());
        result.put("changes", Map.of("has_changes", diff.isHasChanges(),
            "modified_components", modifiedComponents(diff)));
        result.put("publish_check", Map.of("blockers", issues(preview.blockers()), "warnings", issues(preview.warnings())));
        return result;
    }

    private static List<Map<String, String>> issues(List<SubjectPublishGate.Issue> issues) {
        return issues.stream().map(issue -> Map.of("code", issue.code(), "message", issue.message())).toList();
    }

    /** The state publishing compares: the active version and the parts of the draft that differ from it. */
    private static Map<String, Object> publishState(McpServiceDiffVO diff) {
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("active_version", diff.getActiveVersionNumber());
        state.put("changes", modifiedComponents(diff));
        return state;
    }

    /** The change components of a diff, in the canonical component order used by the assistant. */
    private static List<String> modifiedComponents(McpServiceDiffVO diff) {
        Set<String> present = new HashSet<>();
        for (var change : diff.getChanges()) {
            present.add(switch (change.getObjectType()) {
                case BASIC_INFO -> "BASIC_INFO";
                case DATA_SCOPE -> "DATA_SCOPE";
                case TOOL -> "TOOLS";
                case METRIC -> "METRICS";
                case TABLE_RELATION -> "TABLE_RELATIONS";
                case CONCEPT, CONCEPT_RELATION -> "ONTOLOGY";
                case PROMPT -> "PROMPTS";
            });
        }
        List<String> ordered = new ArrayList<>();
        for (String component : List.of("BASIC_INFO", "DATA_SCOPE", "TOOLS", "METRICS", "TABLE_RELATIONS",
            "ONTOLOGY", "PROMPTS")) {
            if (present.contains(component)) {
                ordered.add(component);
            }
        }
        return ordered;
    }

    private String toolState(String serviceId, McpToolType type) {
        return tools.listTools(serviceId).prebuilt().stream().filter(tool -> tool.getToolType() == type)
            .findFirst().map(tool -> tool.isEnabled() ? ENABLED : DISABLED).orElseThrow();
    }

    private static McpToolType prebuiltType(String name) {
        return Arrays.stream(McpToolType.values())
            .filter(type -> type.isPrebuilt() && type.name().equals(name))
            .findFirst()
            .orElseThrow(() -> invalid("tool_type must be the type of a prebuilt tool listed by inspect_mcp_service"));
    }

    private Map<String, Object> currentScopes(List<McpServiceDataScope> scopes) {
        return Map.of("scopes", scopes.stream().map(this::scopeLabel).toList());
    }

    /** The card's lines for a scope, and the normalized items applying it will save. */
    private Map<String, Object> scopeSpec(List<McpServiceDataScope> scopes) {
        Map<String, Object> spec = new LinkedHashMap<>();
        spec.put("scopes", scopes.stream().map(this::scopeLabel).toList());
        spec.put("scope_refs", refs(scopes));
        return spec;
    }

    private static String scopeVersion(List<McpServiceDataScope> scopes) {
        return HashUtils.sha256Hex(JsonUtils.toJson(refs(scopes)));
    }

    private static List<Map<String, Object>> refs(List<McpServiceDataScope> scopes) {
        return scopes.stream().map(McpAssistantProposals::ref).toList();
    }

    private static Map<String, Object> ref(McpServiceDataScope scope) {
        Map<String, Object> ref = new LinkedHashMap<>();
        ref.put("scope_type", scope.getScopeType().name());
        ref.put("reference_id", scope.getReferenceId());
        ref.put("access_mode",
            Objects.requireNonNullElse(scope.getAccessMode(), McpDataScopeAccessMode.IMPORTED_TABLES).name());
        ref.put("allowed_schemas", Objects.requireNonNullElse(scope.getAllowedSchemas(), List.of()));
        return ref;
    }

    /** The scopes a draft's scope_refs describe. */
    private static List<McpServiceDataScope> scopes(JsonNode spec) {
        return JsonUtils.toList(JsonUtils.toJson(spec.path("scope_refs")), DataScopeItemVO.class).stream()
            .map(DataScopeItemVO::toScope).toList();
    }

    /** How the card names a scope: 主题 or 数据源 and its name, plus the schemas a schema scope allows. */
    private String scopeLabel(McpServiceDataScope scope) {
        if (scope.getScopeType() == McpDataScopeType.SUBJECT) {
            return "主题 " + referenceName(scope);
        }
        String label = "数据源 " + referenceName(scope);
        return scope.getAccessMode() == McpDataScopeAccessMode.SCHEMA_SCOPE
            ? label + " · schema " + String.join(", ", scope.getAllowedSchemas())
            : label;
    }

    private String referenceName(McpServiceDataScope scope) {
        String id = scope.getReferenceId();
        return scope.getScopeType() == McpDataScopeType.SUBJECT
            ? subjectDAO.findById(id).map(SubjectPO::getName).orElse(id)
            : dataSourceDAO.findById(id).map(DataSourcePO::getName).orElse(id);
    }

    /** Reads the payload as the given request and checks its constraints as the MCP service API does. */
    private <T> T request(JsonNode payload, Class<T> type) {
        if (!payload.isObject()) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, "payload must be an object");
        }
        T request;
        try {
            request = JsonUtils.fromJson(JsonUtils.toJson(payload), type);
        } catch (DatiException error) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER,
                "payload must use only the documented fields, with their JSON types and enum values");
        }
        var violations = validator.validate(request);
        if (!violations.isEmpty()) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, violations.stream()
                .map(violation -> snakeCase(violation.getPropertyPath().toString()) + ": " + violation.getMessage())
                .sorted().collect(Collectors.joining("; ")));
        }
        return request;
    }

    private static String snakeCase(String path) {
        return path.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toLowerCase(Locale.ROOT);
    }

    private static DatiException invalid(String message) {
        return new DatiException(ErrorCode.SM_ASSISTANT_INVALID_DRAFT, message);
    }
}
