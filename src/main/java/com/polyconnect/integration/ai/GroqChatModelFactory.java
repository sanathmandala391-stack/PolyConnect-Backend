package com.polyconnect.integration.ai;

import dev.langchain4j.model.chat.ChatLanguageModel;
import dev.langchain4j.model.openai.OpenAiChatModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Shared LangChain4j OpenAI-compatible chat model factory configured for Groq.
 * Reads the API key from polyconnect.groq.api-key / GROQ_API_KEY environment variable.
 */
@Component
public class GroqChatModelFactory {

    public static final String DEFAULT_BASE_URL = "https://api.groq.com/openai/v1";
    public static final String DEFAULT_MODEL = "openai/gpt-oss-120b";
    private static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(25);
    private static final Pattern THINK_BLOCK_PATTERN = Pattern.compile("(?is)<think>.*?</think>\\s*");

    private final String configuredApiKey;
    private final String baseUrl;
    private final String modelName;
    private final Map<ModelKey, ChatLanguageModel> modelCache = new ConcurrentHashMap<>();

    private record ModelKey(String apiKey, String baseUrl, String modelName, double temperature, int maxCompletionTokens) {}

    @Autowired
    public GroqChatModelFactory(
            @Value("${polyconnect.groq.api-key:}") String configuredApiKey,
            @Value("${polyconnect.groq.base-url:" + DEFAULT_BASE_URL + "}") String baseUrl,
            @Value("${polyconnect.groq.model:" + DEFAULT_MODEL + "}") String modelName
    ) {
        this.configuredApiKey = configuredApiKey != null ? configuredApiKey.trim() : "";
        this.baseUrl = (baseUrl != null && !baseUrl.isBlank()) ? baseUrl.trim() : DEFAULT_BASE_URL;
        this.modelName = (modelName != null && !modelName.isBlank()) ? modelName.trim() : DEFAULT_MODEL;
    }

    public boolean isConfigured() {
        return !resolveApiKey().isBlank();
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public String getModelName() {
        return modelName;
    }

    /**
     * Returns a cached thread-safe LangChain4j ChatLanguageModel backed by Groq's OpenAI-compatible API.
     */
    public ChatLanguageModel getModel(double temperature, int maxCompletionTokens) {
        String apiKey = resolveApiKey();
        if (apiKey.isBlank()) {
            throw new IllegalStateException("GROQ_API_KEY is not configured.");
        }
        ModelKey key = new ModelKey(apiKey, baseUrl, modelName, temperature, maxCompletionTokens);
        return modelCache.computeIfAbsent(key, k -> OpenAiChatModel.builder()
                .baseUrl(k.baseUrl())
                .apiKey(k.apiKey())
                .modelName(k.modelName())
                .temperature(k.temperature())
                .maxCompletionTokens(k.maxCompletionTokens())
                .timeout(DEFAULT_TIMEOUT)
                .maxRetries(1)
                .build());
    }

    /**
     * Removes any accidental reasoning tags and trims surrounding whitespace.
     */
    public String cleanReplyText(String rawText) {
        if (rawText == null) {
            return "";
        }
        return THINK_BLOCK_PATTERN.matcher(rawText).replaceAll("").trim();
    }

    private String resolveApiKey() {
        if (!configuredApiKey.isBlank()) {
            return configuredApiKey;
        }
        String envKey = System.getenv("GROQ_API_KEY");
        return envKey != null ? envKey.trim() : "";
    }
}
