package com.dati.semantic.domain.service;

import tools.jackson.databind.JsonNode;

import java.time.Duration;
import java.util.Map;
import java.util.function.Consumer;

public interface AssistantModelAdapter {
    boolean configured();

    JsonNode complete(Map<String, Object> payload, Duration timeout);

    void stream(AssistantConfigService.ChatModel model, Map<String, Object> payload,
                Duration timeout, Consumer<JsonNode> events);
}
