package com.polyconnect.integration.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

@Component
public class AiDoubtSolverClient {

    private static final Logger log = LoggerFactory.getLogger(AiDoubtSolverClient.class);

    private final RestClient restClient;
    private final String apiKey;
    private final String modelName;
    private final ObjectMapper objectMapper;
    private final AtomicReference<String> workingModelCache = new AtomicReference<>();

    public AiDoubtSolverClient(
            @Qualifier("aiRestClientBuilder") RestClient.Builder aiRestClientBuilder,
            ObjectMapper objectMapper,
            @Value("${polyconnect.gemini.api-key:}") String apiKey,
            @Value("${polyconnect.gemini.model:gemini-3.5-flash-lite}") String modelName
    ) {
        String envKey = System.getenv("GEMINI_API_KEY");
        this.apiKey = (apiKey != null && !apiKey.isBlank()) ? apiKey.trim() : (envKey != null ? envKey.trim() : "");
        this.modelName = (modelName != null && !modelName.isBlank()) ? modelName.trim() : "gemini-3.5-flash-lite";
        this.restClient = aiRestClientBuilder
                .baseUrl("https://generativelanguage.googleapis.com/v1beta")
                .defaultHeader("User-Agent", "PolyConnect-SBTET-AI")
                .build();
        this.objectMapper = objectMapper;
    }

    public String solveDoubt(String subjectCode, String subjectName, String topic, String questionText, String base64Image) {
        final String effectiveKey = (this.apiKey != null && !this.apiKey.isBlank())
                ? this.apiKey
                : System.getenv("GEMINI_API_KEY");

        if (effectiveKey == null || effectiveKey.isBlank()) {
            return generateFallbackResponse(questionText);
        }

        try {
            String systemPrompt = """
                You are the official State Board of Technical Education and Training (SBTET) Telangana AI Academic Mentor on PolyConnect.
                Provide a clear, accurate, step-by-step solution for diploma/polytechnic engineering students.
                Include principles, formulas, step-by-step working out with units, code snippets if applicable, and SBTET board exam tips in clean Markdown.
                """;

            String promptText = String.format("""
                %s

                Subject: %s (%s)
                Topic: %s

                Student Question:
                %s
                """,
                systemPrompt,
                subjectName != null ? subjectName : "Diploma Subject",
                subjectCode != null ? subjectCode : "DIPLOMA",
                topic != null ? topic : "Academic Doubt",
                questionText
            );

            List<Map<String, Object>> parts = new ArrayList<>();

            // Attach image/PDF if provided
            if (base64Image != null && !base64Image.isBlank() && base64Image.startsWith("data:")) {
                try {
                    String cleanBase64 = base64Image.contains(",") ? base64Image.split(",")[1] : base64Image;
                    String mimeType = base64Image.startsWith("data:application/pdf") ? "application/pdf" : "image/jpeg";

                    Map<String, Object> inlineData = new HashMap<>();
                    inlineData.put("mimeType", mimeType);
                    inlineData.put("data", cleanBase64);

                    Map<String, Object> imagePart = new HashMap<>();
                    imagePart.put("inlineData", inlineData);
                    parts.add(imagePart);
                } catch (Exception ignore) {}
            }

            Map<String, Object> textPart = new HashMap<>();
            textPart.put("text", promptText);
            parts.add(textPart);

            Map<String, Object> contents = new HashMap<>();
            contents.put("parts", parts);

            Map<String, Object> requestBody = new HashMap<>();
            requestBody.put("contents", List.of(contents));
            requestBody.put("generationConfig", Map.of("temperature", 0.25, "maxOutputTokens", 1200));

            LinkedHashSet<String> candidateModels = new LinkedHashSet<>();
            String cachedModel = workingModelCache.get();
            if (cachedModel != null && !cachedModel.isBlank()) candidateModels.add(cachedModel);
            candidateModels.add(this.modelName);
            candidateModels.add("gemini-3.5-flash-lite");
            candidateModels.add("gemini-flash-lite-latest");
            candidateModels.add("gemini-3.5-flash");
            candidateModels.add("gemini-3.8-flash");
            candidateModels.add("gemini-flash-latest");

            for (String model : candidateModels) {
                try {
                    String responseBody = restClient.post()
                            .uri("/models/" + model + ":generateContent")
                            .header("x-goog-api-key", effectiveKey)
                            .contentType(MediaType.APPLICATION_JSON)
                            .body(requestBody)
                            .retrieve()
                            .body(String.class);

                    if (responseBody != null) {
                        workingModelCache.compareAndSet(null, model);
                        JsonNode root = objectMapper.readTree(responseBody);
                        JsonNode candidate = root.path("candidates").get(0);
                        String generatedText = candidate.path("content").path("parts").get(0).path("text").asText();
                        if (generatedText != null && !generatedText.isBlank()) {
                            return generatedText;
                        }
                    }
                } catch (Exception ex) {
                    if (model.equals(workingModelCache.get())) {
                        workingModelCache.compareAndSet(model, null);
                    }
                    log.warn("Gemini model {} failed: {}", model, ex.getMessage());
                }
            }
        } catch (Exception ex) {
            log.error("AI Doubt Solver error: {}", ex.getMessage());
        }

        return generateFallbackResponse(questionText);
    }

    private String generateFallbackResponse(String question) {
        return "### SBTET AI Academic Mentor\n\n" +
               "Here is guidance for your academic query: **" + question + "**\n\n" +
               "1. **Core Concept:** Please verify the formula and step-by-step principles for this diploma topic.\n" +
               "2. **Board Exam Tip:** Ensure you draw neat diagrams and write all unit conversions clearly in your SBTET examination papers.";
    }

    /**
     * Generates a concise, factual student-friendly summary of an official SBTET circular PDF.
     */
    public String summarizeCircular(String title, String circularType, String extractedPdfText) {
        final String effectiveKey = (this.apiKey != null && !this.apiKey.isBlank())
                ? this.apiKey
                : System.getenv("GEMINI_API_KEY");

        String snippet = extractedPdfText != null ? extractedPdfText.trim() : "";
        if (snippet.length() > 6500) {
            snippet = snippet.substring(0, 6500);
        }

        if (effectiveKey == null || effectiveKey.isBlank() || snippet.isBlank()) {
            return buildDeterministicCircularSummary(title, circularType, snippet);
        }

        try {
            String promptText = String.format("""
                You are an official assistant for Telangana State Board of Technical Education & Training (SBTET) students.
                Summarize the circular below in simple, clear English so every polytechnic student understands:
                1. Purpose (what this circular is about)
                2. Who is affected (branches, semesters, schemes if mentioned)
                3. Important dates / fees / timetable / action required (ONLY exact values from text; never invent dates).
                Keep it factual, concise (max 120 words), and under 5 bullet points.

                Title: %s
                Type: %s
                Document Text:
                %s
                """,
                title != null ? title : "SBTET Circular",
                circularType != null ? circularType : "Official Circular",
                snippet
            );

            Map<String, Object> requestBody = new HashMap<>();
            requestBody.put("contents", List.of(Map.of("parts", List.of(Map.of("text", promptText)))));
            requestBody.put("generationConfig", Map.of("temperature", 0.15, "maxOutputTokens", 450));

            LinkedHashSet<String> candidateModels = new LinkedHashSet<>();
            String cachedModel = workingModelCache.get();
            if (cachedModel != null && !cachedModel.isBlank()) candidateModels.add(cachedModel);
            candidateModels.add(this.modelName);
            candidateModels.add("gemini-3.5-flash-lite");
            candidateModels.add("gemini-flash-lite-latest");

            for (String model : candidateModels) {
                try {
                    String responseBody = restClient.post()
                            .uri("/models/" + model + ":generateContent")
                            .header("x-goog-api-key", effectiveKey)
                            .contentType(MediaType.APPLICATION_JSON)
                            .body(requestBody)
                            .retrieve()
                            .body(String.class);

                    if (responseBody != null) {
                        workingModelCache.compareAndSet(null, model);
                        JsonNode root = objectMapper.readTree(responseBody);
                        JsonNode candidate = root.path("candidates").get(0);
                        String generatedText = candidate.path("content").path("parts").get(0).path("text").asText();
                        if (generatedText != null && !generatedText.isBlank()) {
                            return generatedText.trim();
                        }
                    }
                } catch (Exception ex) {
                    log.warn("Gemini circular summary failed for {}: {}", model, ex.getMessage());
                }
            }
        } catch (Exception ex) {
            log.warn("Circular AI summarization fallback used: {}", ex.getMessage());
        }

        return buildDeterministicCircularSummary(title, circularType, snippet);
    }

    private String buildDeterministicCircularSummary(String title, String circularType, String text) {
        StringBuilder sb = new StringBuilder();
        sb.append("Official ").append(circularType != null ? circularType : "SBTET").append(" Notice: ")
          .append(title != null ? title : "Notification").append(". ");
        if (text != null && !text.isBlank()) {
            String compact = text.replaceAll("\\s+", " ").trim();
            sb.append(compact.length() > 380 ? compact.substring(0, 380) + "..." : compact);
        } else {
            sb.append("Please review the attached official SBTET PDF circular for complete dates and instructions.");
        }
        return sb.toString();
    }
}
