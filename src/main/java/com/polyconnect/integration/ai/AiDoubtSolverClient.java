package com.polyconnect.integration.ai;

import com.polyconnect.ai.rag.RagDocumentParser;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.output.Response;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class AiDoubtSolverClient {

    private static final Logger log = LoggerFactory.getLogger(AiDoubtSolverClient.class);
    private static final double DOUBT_TEMPERATURE = 0.25;
    private static final int DOUBT_MAX_COMPLETION_TOKENS = 2048;
    private static final double CIRCULAR_TEMPERATURE = 0.15;
    private static final int CIRCULAR_MAX_COMPLETION_TOKENS = 1024;

    private final GroqChatModelFactory groqFactory;
    private final RagDocumentParser documentParser;

    public AiDoubtSolverClient(
            GroqChatModelFactory groqFactory,
            RagDocumentParser documentParser
    ) {
        this.groqFactory = groqFactory;
        this.documentParser = documentParser;
    }

    public String solveDoubt(String subjectCode, String subjectName, String topic, String questionText, String base64Image) {
        if (!groqFactory.isConfigured()) {
            return generateFallbackResponse(questionText);
        }

        try {
            String systemPrompt = """
                You are the official State Board of Technical Education and Training (SBTET) Telangana AI Academic Mentor on PolyConnect.
                Provide a clear, accurate, step-by-step solution for diploma/polytechnic engineering students.
                Include principles, formulas, step-by-step working out with units, code snippets if applicable, and SBTET board exam tips in clean Markdown.
                """;

            StringBuilder userPrompt = new StringBuilder(String.format("""
                Subject: %s (%s)
                Topic: %s

                Student Question:
                %s
                """,
                subjectName != null ? subjectName : "Diploma Subject",
                subjectCode != null ? subjectCode : "DIPLOMA",
                topic != null ? topic : "Academic Doubt",
                questionText != null ? questionText : ""
            ));

            appendAttachmentContext(userPrompt, base64Image);

            String generatedText = generateText(
                    systemPrompt,
                    userPrompt.toString(),
                    DOUBT_TEMPERATURE,
                    DOUBT_MAX_COMPLETION_TOKENS
            );
            if (!generatedText.isBlank()) {
                return generatedText;
            }
        } catch (Exception ex) {
            log.warn("Groq doubt solver failed for model {}: {}", groqFactory.getModelName(), ex.getMessage());
        }

        return generateFallbackResponse(questionText);
    }

    /**
     * Generates a concise, factual student-friendly summary of an official SBTET circular PDF.
     */
    public String summarizeCircular(String title, String circularType, String extractedPdfText) {
        String snippet = extractedPdfText != null ? extractedPdfText.trim() : "";
        if (snippet.length() > 6500) {
            snippet = snippet.substring(0, 6500);
        }

        if (!groqFactory.isConfigured() || snippet.isBlank()) {
            return buildDeterministicCircularSummary(title, circularType, snippet);
        }

        try {
            String systemPrompt = """
                You are an official assistant for Telangana State Board of Technical Education & Training (SBTET) students.
                Summarize the circular below in simple, clear English so every polytechnic student understands:
                1. Purpose (what this circular is about)
                2. Who is affected (branches, semesters, schemes if mentioned)
                3. Important dates / fees / timetable / action required (ONLY exact values from text; never invent dates).
                Keep it factual, concise (max 120 words), and under 5 bullet points.
                """;

            String userPrompt = String.format("""
                Title: %s
                Type: %s
                Document Text:
                %s
                """,
                title != null ? title : "SBTET Circular",
                circularType != null ? circularType : "Official Circular",
                snippet
            );

            String generatedText = generateText(
                    systemPrompt,
                    userPrompt,
                    CIRCULAR_TEMPERATURE,
                    CIRCULAR_MAX_COMPLETION_TOKENS
            );
            if (!generatedText.isBlank()) {
                return generatedText;
            }
        } catch (Exception ex) {
            log.warn("Groq circular summary failed for model {}: {}", groqFactory.getModelName(), ex.getMessage());
        }

        return buildDeterministicCircularSummary(title, circularType, snippet);
    }

    private String generateText(String systemPrompt, String userPrompt, double temperature, int maxCompletionTokens) {
        List<ChatMessage> messages = List.of(
                SystemMessage.from(systemPrompt),
                UserMessage.from(userPrompt)
        );
        Response<AiMessage> response = groqFactory.getModel(temperature, maxCompletionTokens).generate(messages);
        if (response == null || response.content() == null) {
            return "";
        }
        return groqFactory.cleanReplyText(response.content().text());
    }

    private void appendAttachmentContext(StringBuilder prompt, String base64Attachment) {
        if (base64Attachment == null || base64Attachment.isBlank()) {
            return;
        }
        String lower = base64Attachment.toLowerCase();
        if (lower.startsWith("data:image/")) {
            prompt.append("\n[Note: Student attached an image. The configured text model cannot inspect image pixels directly; solve from the written question and mention any diagram/values needed if unclear.]\n");
            return;
        }
        if (lower.startsWith("data:application/pdf") || lower.startsWith("data:text/") || !lower.startsWith("data:")) {
            String extracted = documentParser.extractText(base64Attachment);
            if (extracted != null && !extracted.isBlank()) {
                String clean = extracted.length() > 5000 ? extracted.substring(0, 5000) + "\n...[truncated]" : extracted;
                prompt.append("\n--- [ATTACHED DOCUMENT CONTENT] ---\n")
                        .append(clean)
                        .append("\n-----------------------------------\n");
            }
        }
    }

    private String generateFallbackResponse(String question) {
        return "### SBTET AI Academic Mentor\n\n" +
               "Here is guidance for your academic query: **" + question + "**\n\n" +
               "1. **Core Concept:** Please verify the formula and step-by-step principles for this diploma topic.\n" +
               "2. **Board Exam Tip:** Ensure you draw neat diagrams and write all unit conversions clearly in your SBTET examination papers.";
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
