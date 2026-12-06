package com.dati.mcp.domain.service;

import com.dati.mcp.audit.McpAuditTrail;
import com.dati.mcp.domain.model.ToolError;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.JsonUtils;
import com.dati.mcp.domain.model.McpServiceSnapshot;
import com.dati.mcp.domain.model.McpServiceStatus;
import com.dati.mcp.repository.dao.McpServiceDAO;
import com.dati.mcp.repository.po.McpServicePO;
import com.dati.mcp.server.converter.ToolDefinitionConverter;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.model.ResourceType;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.model.AssistantReasoningEffort;
import com.dati.semantic.domain.service.AssistantConfigService;
import io.modelcontextprotocol.spec.McpSchema;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Orchestrates playground conversations for a published MCP service: the model decides
 * which governed tools to call, this service executes them through the same pipeline the
 * MCP endpoint uses, feeds results back, and repeats until the model answers. All rounds
 * happen inside one request; the caller receives the final reply plus the full tool trace.
 */
@Slf4j
@Service
public class PlaygroundChatService {

    private static final int MAX_TOOL_RESULT_CHARS = 20_000;

    /** One executed tool call in the trace returned to the UI. */
    public record ToolTrace(String name, Map<String, Object> arguments, boolean success, String resultPreview) {
    }

    /** Playground round outcome: final assistant reply plus every tool call executed. */
    public record PlaygroundResult(String reply, List<ToolTrace> toolCalls) {
    }

    private final LlmChatClient llmClient;
    private final McpServiceDAO mcpServiceDAO;
    private final McpActiveSnapshotCache snapshots;
    private final ToolDefinitionConverter toolDefinitionConverter;
    private final PublishedToolDispatcher dispatcher;
    private final PermissionService permissionService;
    private final PlaygroundLlmClientFactory clientFactory;
    private final AssistantConfigService assistantConfigService;
    private final int maxRounds;
    private final McpAuditTrail audit;
    private final McpServiceInstructions instructions;

    public PlaygroundChatService(LlmChatClient llmClient,
                                 PlaygroundLlmClientFactory clientFactory,
                                 McpServiceDAO mcpServiceDAO,
                                 McpActiveSnapshotCache snapshots,
                                 ToolDefinitionConverter toolDefinitionConverter,
                                 PublishedToolDispatcher dispatcher,
                                 PermissionService permissionService,
                                 AssistantConfigService assistantConfigService,
                                 McpAuditTrail audit,
                                 McpServiceInstructions instructions,
                                 @Value("${dati.llm.max-rounds:12}") int maxRounds) {
        this.instructions = instructions;
        this.llmClient = llmClient;
        this.clientFactory = clientFactory;
        this.mcpServiceDAO = mcpServiceDAO;
        this.snapshots = snapshots;
        this.toolDefinitionConverter = toolDefinitionConverter;
        this.dispatcher = dispatcher;
        this.permissionService = permissionService;
        this.assistantConfigService = assistantConfigService;
        this.maxRounds = maxRounds;
        this.audit = audit;
    }

    /** Verifies the current user may use the playground of this service; call before allocating resources. */
    public void requireAccess(String serviceId) {
        requirePublishedService(serviceId);
    }

    private McpServicePO requirePublishedService(String serviceId) {
        McpServicePO service = mcpServiceDAO.findById(serviceId)
            .orElseThrow(() -> new DatiException(ErrorCode.MS_SERVICE_NOT_FOUND));
        permissionService.requireCurrentUser(ResourceType.MCP_SERVICE, serviceId, Permission.EDIT, service.getCreatedBy());
        if (service.getStatus() == McpServiceStatus.DISABLED) {
            throw new DatiException(ErrorCode.MS_SERVICE_STATUS_INVALID, service.getStatus());
        }
        if (service.getStatus() != McpServiceStatus.PUBLISHED || service.getActiveVersionId() == null) {
            throw new DatiException(ErrorCode.MS_SERVICE_NOT_PUBLISHED);
        }
        return service;
    }

    public PlaygroundResult chat(String serviceId, List<Map<String, String>> history, String message) {
        return chat(serviceId, history, message, trace -> { });
    }

    /** Chat variant reporting each executed tool call as it completes, for streaming UIs. */
    public PlaygroundResult chat(String serviceId, List<Map<String, String>> history, String message,
                                 java.util.function.Consumer<ToolTrace> onToolTrace) {
        return doChat(serviceId, history, message, null, null, onToolTrace, delta -> { }, piece -> { });
    }

    /** One chat turn with an explicit assistant model pick; null falls back to the default. */
    public PlaygroundResult chat(String serviceId, List<Map<String, String>> history, String message,
                                 String modelId, String reasoningEffort,
                                 java.util.function.Consumer<ToolTrace> onToolTrace,
                                 java.util.function.Consumer<String> onDelta) {
        return doChat(serviceId, history, message, modelId, reasoningEffort, onToolTrace, onDelta, piece -> { });
    }

    /** One chat turn that also reports model reasoning/thinking deltas. */
    public PlaygroundResult chat(String serviceId, List<Map<String, String>> history, String message,
                                 String modelId, String reasoningEffort,
                                 java.util.function.Consumer<ToolTrace> onToolTrace,
                                 java.util.function.Consumer<String> onDelta,
                                 java.util.function.Consumer<String> onReasoning) {
        return doChat(serviceId, history, message, modelId, reasoningEffort, onToolTrace, onDelta, onReasoning);
    }

    private PlaygroundResult doChat(String serviceId, List<Map<String, String>> history, String message,
                                    String modelId, String reasoningEffort,
                                    java.util.function.Consumer<ToolTrace> onToolTrace,
                                    java.util.function.Consumer<String> onDelta,
                                    java.util.function.Consumer<String> onReasoning) {
        LlmChatClient resolved = clientFactory == null ? null : clientFactory.create(modelId);
        LlmChatClient llmClient = resolved != null ? resolved : this.llmClient;
        if (!llmClient.configured()) {
            throw new DatiException(ErrorCode.MS_LLM_NOT_CONFIGURED);
        }
        McpServicePO service = requirePublishedService(serviceId);
        AssistantReasoningEffort effort = assistantConfigService.playgroundEffort(modelId, reasoningEffort);
        String effortName = effort == null ? null : effort.name();
        McpServiceSnapshot.SnapshotContent content = snapshots.get(serviceId, service.getActiveVersionId());
        if (content == null) {
            throw new DatiException(ErrorCode.MS_SERVICE_NOT_PUBLISHED);
        }

        Map<String, String> nameMapping = new HashMap<>();
        List<LlmChatClient.ToolSpec> tools = toToolSpecs(toolDefinitionConverter.convert(content), nameMapping);
        if (tools.isEmpty()) {
            throw new DatiException(ErrorCode.MS_SERVICE_NOT_PUBLISHED);
        }

        List<Map<String, Object>> messages = new ArrayList<>();
        messages.add(Map.of("role", "system", "content", systemPrompt(content, tools)));
        if (history != null) {
            for (Map<String, String> entry : history) {
                messages.add(Map.of("role", entry.get("role"), "content", entry.get("content")));
            }
        }
        messages.add(Map.of("role", "user", "content", message));

        List<ToolTrace> traces = new ArrayList<>();
        for (int round = 0; round < maxRounds; round++) {
            LlmChatClient.ChatOutcome outcome = llmClient.chatStreaming(messages, tools, onDelta, onReasoning, effortName);
            if (!outcome.toolCalls().isEmpty()) {
                log.info("Playground round {}: {}", round, outcome.toolCalls().stream()
                    .map(LlmChatClient.ToolCall::name).toList());
            }
            if (outcome.toolCalls().isEmpty()) {
                String reply = outcome.content() == null || outcome.content().isBlank()
                    ? "" : outcome.content();
                return new PlaygroundResult(reply, traces);
            }

            // Echo the assistant turn with its raw tool calls, then append each tool result.
            List<Map<String, Object>> rawCalls = new ArrayList<>();
            for (LlmChatClient.ToolCall call : outcome.toolCalls()) {
                rawCalls.add(Map.of(
                    "id", call.id(),
                    "type", "function",
                    "function", Map.of("name", call.name(), "arguments", JsonUtils.toJson(call.arguments()))));
            }
            Map<String, Object> assistantMessage = new HashMap<>();
            assistantMessage.put("role", "assistant");
            assistantMessage.put("content", outcome.content() == null ? "" : outcome.content());
            assistantMessage.put("tool_calls", rawCalls);
            messages.add(assistantMessage);

            for (LlmChatClient.ToolCall call : outcome.toolCalls()) {
                ToolTrace trace = executeTool(serviceId, service.getActiveVersionNumber(), content, call, nameMapping);
                traces.add(trace);
                onToolTrace.accept(trace);
                messages.add(Map.of(
                    "role", "tool",
                    "tool_call_id", call.id(),
                    "content", trace.resultPreview()));
            }
        }
        throw new DatiException(ErrorCode.MS_LLM_ROUNDS_EXCEEDED);
    }

    private ToolTrace executeTool(String serviceId, Integer version, McpServiceSnapshot.SnapshotContent content,
                                  LlmChatClient.ToolCall call, Map<String, String> nameMapping) {
        String name = nameMapping.getOrDefault(call.name(), call.name());
        try {
            var data = audit.record(serviceId, version, "WEB_CHAT", name, call.arguments(), () -> {
                var tool = dispatcher.resolve(content, name).filter(resolved -> !resolved.toolType().isGovernanceOnly())
                    .orElseThrow(() -> new ToolExecuteException(ToolError.TOOL_NOT_FOUND));
                return dispatcher.execute(serviceId, content, tool, call.arguments(), null, subjectId -> true);
            });
            return new ToolTrace(call.name(), call.arguments(), true, truncate(JsonUtils.toJson(data)));
        } catch (Exception e) {
            log.warn("Playground tool {} failed: {}", call.name(), e.getMessage());
            String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            return new ToolTrace(call.name(), call.arguments(), false, truncate("Error: " + message));
        }
    }

    private List<LlmChatClient.ToolSpec> toToolSpecs(List<McpSchema.Tool> tools, Map<String, String> nameMapping) {
        List<LlmChatClient.ToolSpec> specs = new ArrayList<>();
        Set<String> usedNames = new HashSet<>();
        for (McpSchema.Tool tool : tools) {
            Map<String, Object> parameters = JsonUtils.toMap(JsonUtils.toJson(tool.inputSchema()));
            String llmName = sanitizeToolName(tool.name(), usedNames);
            specs.add(new LlmChatClient.ToolSpec(llmName, tool.description(), parameters));
            nameMapping.put(llmName, tool.name());
        }
        return specs;
    }

    /** Maps an OpenAI-safe tool name (^[a-zA-Z0-9_-]{1,64}$) back to the snapshot tool name. */
    private String sanitizeToolName(String name, Set<String> usedNames) {
        String sanitized = name.replaceAll("[^a-zA-Z0-9_-]", "_");
        if (sanitized.length() > 64) {
            sanitized = sanitized.substring(0, 64);
        }
        String candidate = sanitized;
        int suffix = 2;
        while (!usedNames.add(candidate)) {
            String tail = "_" + suffix++;
            candidate = sanitized.substring(0, Math.min(sanitized.length(), 64 - tail.length())) + tail;
        }
        return candidate;
    }

    private String systemPrompt(McpServiceSnapshot.SnapshotContent content, List<LlmChatClient.ToolSpec> tools) {
        // Name and description as published: the service row may hold unpublished draft edits
        var info = content.getServiceInfo();
        StringBuilder prompt = new StringBuilder()
            .append("You are a data Q&A assistant embedded in the XIAOAI console, answering questions ")
            .append("about the data published through the MCP service \"").append(info.getName()).append("\". ")
            .append("Use the provided tools to look up metadata and query data before answering; never invent rows or columns. ")
            .append("Keep answers concise, cite concrete numbers from tool results, and answer in the user's language.\n")
            // No caller: this prompt goes to an external model, which must not receive console user names or ids
            .append(instructions.build(info.getName(), info.getDescription(), content,
                tools.stream().map(LlmChatClient.ToolSpec::name).toList(), null))
            .append('\n');
        boolean metricToolEnabled = tools.stream().anyMatch(t -> t.name().startsWith("query_metric"));
        List<McpServiceSnapshot.MetricDraft> metrics = content.getMetrics() == null ? List.of() : content.getMetrics();
        if (metricToolEnabled && !metrics.isEmpty()) {
            prompt.append("Published metrics (query them with query_metric passing the exact id): ");
            for (McpServiceSnapshot.MetricDraft metric : metrics) {
                prompt.append("[id: ").append(metric.metricId()).append("] ").append(metric.name())
                    .append(" (code: ").append(metric.code()).append(")");
                if (metric.aliases() != null && !metric.aliases().isEmpty()) {
                    prompt.append(" (aliases: ").append(String.join(", ", metric.aliases())).append(")");
                }
                if (metric.description() != null && !metric.description().isBlank()) {
                    prompt.append(" — ").append(metric.description());
                }
                prompt.append("; ");
            }
            prompt.append("For questions about a metric, call query_metric directly instead of exploring tables. ");
        }
        return prompt.toString();
    }

    private String truncate(String text) {
        if (text == null) {
            return "";
        }
        // Marked so the model sees the result was truncated, which the date rules ask it to account for
        return text.length() <= MAX_TOOL_RESULT_CHARS ? text
            : text.substring(0, MAX_TOOL_RESULT_CHARS) + "… [truncated at " + MAX_TOOL_RESULT_CHARS + " characters]";
    }
}
