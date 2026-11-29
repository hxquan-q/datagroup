package com.dati.semantic.domain.service;

/**
 * Minimal chat-completion access for the semantic configuration assistant.
 * Implementations target OpenAI-compatible endpoints; callers receive raw text
 * and own all prompt construction and response parsing.
 */
public interface AssistantLlmClient {

    /** Whether an API key is configured; the assistant stays closed otherwise. */
    boolean configured();

    /** Runs one completion and returns the raw content of the first choice. */
    String complete(String systemPrompt, String userPrompt);
}
