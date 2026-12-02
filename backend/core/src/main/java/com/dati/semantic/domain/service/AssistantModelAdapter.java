package com.dati.semantic.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import tools.jackson.databind.JsonNode;

import java.time.Duration;
import java.util.Map;
import java.util.function.Consumer;

public interface AssistantModelAdapter {
    boolean configured();

    JsonNode complete(Map<String, Object> payload, Duration timeout);

    void stream(AssistantConfigService.ChatModel model, Map<String, Object> payload,
                Duration timeout, Consumer<JsonNode> events);

    final class StreamTimeout extends DatiException {
        StreamTimeout() {
            super(ErrorCode.SM_ASSISTANT_LLM_FAILED);
        }
    }
}
