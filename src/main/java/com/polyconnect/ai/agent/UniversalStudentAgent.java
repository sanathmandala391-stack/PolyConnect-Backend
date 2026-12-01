package com.polyconnect.ai.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.polyconnect.ai.rag.RagService;
import com.polyconnect.ai.tools.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.*;

@Component
public class UniversalStudentAgent {

    private static final Logger log = LoggerFactory.getLogger(UniversalStudentAgent.class);

    private final AttendanceTools attendanceTools;
    private final ResultTools resultTools;
    private final HallTicketTools hallTicketTools;
    private final FeeTools feeTools;
    private final NotificationTools notificationTools;
    private final StudentProfileTools profileTools;
    private final AcademicTools academicTools;
    private final StudentActionTools actionTools;
    private final RagService ragService;

    private final RestClient restClient;
    private final String apiKey;
    private final String defaultModel;
    private final ObjectMapper objectMapper;

    public record AgentResponse(String replyText, List<String> toolsInvoked) {}

    public UniversalStudentAgent(
            AttendanceTools attendanceTools,
            ResultTools resultTools,
            HallTicketTools hallTicketTools,
            FeeTools feeTools,
            NotificationTools notificationTools,
            StudentProfileTools profileTools,
            AcademicTools academicTools,
            StudentActionTools actionTools,
            RagService ragService,
            @Qualifier("aiRestClientBuilder") RestClient.Builder aiRestClientBuilder,
            ObjectMapper objectMapper,
            @Value("${polyconnect.gemini.api-key:}") String apiKey,
            @Value("${polyconnect.gemini.model:gemini-3.6-flash}") String defaultModel
    ) {
        this.attendanceTools = attendanceTools;
        this.resultTools = resultTools;
        this.hallTicketTools = hallTicketTools;
        this.feeTools = feeTools;
        this.notificationTools = notificationTools;
        this.profileTools = profileTools;
        this.academicTools = academicTools;
        this.actionTools = actionTools;
        this.ragService = ragService;

        String envKey = System.getenv("GEMINI_API_KEY");
        this.apiKey = (apiKey != null && !apiKey.isBlank()) ? apiKey.trim() : (envKey != null ? envKey.trim() : "");
        this.defaultModel = (defaultModel != null && !defaultModel.isBlank()) ? defaultModel.trim() : "gemini-3.6-flash";

        this.restClient = aiRestClientBuilder
                .baseUrl("https://generativelanguage.googleapis.com/v1beta")
                .defaultHeader("User-Agent", "PolyConnect-Universal-AI-Agent")
                .build();
        this.objectMapper = objectMapper;
    }

    public AgentResponse execute(String userMessage, List<Map<String, String>> conversationHistory) {
        return execute(userMessage, null, conversationHistory);
    }

    /**
     * Executes the user query through the Universal Agent with tool calling, RAG document understanding, and conversation memory.
     */
    public AgentResponse execute(String userMessage, String attachmentText, List<Map<String, String>> conversationHistory) {
        List<String> toolsInvoked = new ArrayList<>();
        String effectiveKey = (this.apiKey != null && !this.apiKey.isBlank()) ? this.apiKey : System.getenv("GEMINI_API_KEY");

        // Format query with attached study document text if provided (RAG for document uploads)
        String effectiveUserMessage = userMessage;
        if (attachmentText != null && !attachmentText.isBlank()) {
            String cleanText = attachmentText.length() > 5000 ? attachmentText.substring(0, 5000) + "\n...[truncated]" : attachmentText;
            effectiveUserMessage = userMessage + "\n\n--- [ATTACHED STUDY MATERIAL / DOCUMENT CONTENT] ---\n" + cleanText + "\n-------------------------------------------------";
        }

        // Rule-based fallback if no Gemini key or offline
        if (effectiveKey == null || effectiveKey.isBlank()) {
            return executeOfflineFallback(effectiveUserMessage, toolsInvoked);
        }

        try {
            List<Map<String, Object>> contents = new ArrayList<>();

            // 1. Add conversation history
            if (conversationHistory != null) {
                for (Map<String, String> prev : conversationHistory) {
                    String role = "user".equalsIgnoreCase(prev.get("role")) ? "user" : "model";
                    contents.add(Map.of(
                        "role", role,
                        "parts", List.of(Map.of("text", prev.get("content")))
                    ));
                }
            }

            // 2. Add current user query (with document context)
            contents.add(Map.of(
                "role", "user",
                "parts", List.of(Map.of("text", effectiveUserMessage))
            ));

            // 3. Build tool declarations
            List<Map<String, Object>> toolDeclarations = buildToolDeclarations();
            Map<String, Object> requestBody = new HashMap<>();
            requestBody.put("systemInstruction", Map.of(
                "parts", List.of(Map.of("text", AgentSystemPrompt.SYSTEM_PROMPT))
            ));
            requestBody.put("contents", contents);
            requestBody.put("tools", List.of(Map.of("functionDeclarations", toolDeclarations)));

            String[] candidateModels = new String[]{
                this.defaultModel,
                "gemini-2.5-flash-lite",
                "gemini-flash-latest",
                "gemini-1.5-flash",
                "gemini-2.0-flash",
                "gemini-3.6-flash"
            };

            for (String model : candidateModels) {
                try {
                    String responseBody = restClient.post()
                            .uri("/models/" + model + ":generateContent")
                            .header("x-goog-api-key", effectiveKey)
                            .contentType(MediaType.APPLICATION_JSON)
                            .body(requestBody)
                            .retrieve()
                            .body(String.class);

                    if (responseBody == null) continue;

                    JsonNode root = objectMapper.readTree(responseBody);
                    JsonNode candidate = root.path("candidates").get(0);
                    JsonNode content = candidate.path("content");
                    JsonNode parts = content.path("parts");

                    // Check if Gemini invoked a function call
                    boolean hadFunctionCall = false;
                    for (JsonNode part : parts) {
                        if (part.has("functionCall")) {
                            hadFunctionCall = true;
                            String fnName = part.path("functionCall").path("name").asText();
                            JsonNode fnArgs = part.path("functionCall").path("args");
                            toolsInvoked.add(fnName);

                            // Execute Java tool
                            Map<String, Object> toolResult = dispatchTool(fnName, fnArgs);

                            // Add model's tool call to conversation turn
                            contents.add(Map.of(
                                "role", "model",
                                "parts", List.of(Map.of("functionCall", part.path("functionCall")))
                            ));

                            // Add function response back to conversation turn
                            contents.add(Map.of(
                                "role", "function",
                                "parts", List.of(Map.of(
                                    "functionResponse", Map.of(
                                        "name", fnName,
                                        "response", toolResult
                                    )
                                ))
                            ));
                        }
                    }

                    if (hadFunctionCall) {
                        // Query Gemini for the final natural language answer grounded in the tool output
                        Map<String, Object> finalRequestBody = new HashMap<>();
                        finalRequestBody.put("systemInstruction", Map.of(
                            "parts", List.of(Map.of("text", AgentSystemPrompt.SYSTEM_PROMPT))
                        ));
                        finalRequestBody.put("contents", contents);

                        String finalResponse = restClient.post()
                                .uri("/models/" + model + ":generateContent")
                                .header("x-goog-api-key", effectiveKey)
                                .contentType(MediaType.APPLICATION_JSON)
                                .body(finalRequestBody)
                                .retrieve()
                                .body(String.class);

                        if (finalResponse != null) {
                            JsonNode finalRoot = objectMapper.readTree(finalResponse);
                            String finalText = finalRoot.path("candidates").get(0).path("content").path("parts").get(0).path("text").asText();
                            return new AgentResponse(finalText, toolsInvoked);
                        }
                    } else {
                        // Direct conversational / academic answer
                        String text = parts.get(0).path("text").asText();
                        return new AgentResponse(text, toolsInvoked);
                    }
                } catch (Exception ex) {
                    log.warn("Gemini model {} encountered issue: {}", model, ex.getMessage());
                }
            }
        } catch (Exception ex) {
            log.error("Universal agent execution error: {}", ex.getMessage());
        }

        return executeOfflineFallback(userMessage, toolsInvoked);
    }

    /**
     * Dispatches the function call to the corresponding verified Spring Boot tool.
     */
    private Map<String, Object> dispatchTool(String name, JsonNode args) {
        try {
            return switch (name) {
                case "getMyAttendance" -> attendanceTools.getMyAttendance();
                case "getAttendanceHistory" -> attendanceTools.getAttendanceHistory();
                case "calculateAttendanceTarget" -> {
                    int target = args.has("targetPercentage") ? args.path("targetPercentage").asInt(75) : 75;
                    yield attendanceTools.calculateAttendanceTarget(target);
                }
                case "getMyConsolidatedResults" -> resultTools.getMyConsolidatedResults();
                case "getMySemesterResults" -> {
                    String sem = args.has("semester") ? args.path("semester").asText("") : "";
                    yield resultTools.getMySemesterResults(sem);
                }
                case "getMyFeeStatus" -> feeTools.getMyFeeStatus();
                case "getMyHallTicket" -> hallTicketTools.getMyHallTicket();
                case "getMyNotifications" -> notificationTools.getMyNotifications();
                case "searchSbtetCirculars" -> {
                    String q = args.has("query") ? args.path("query").asText("") : "";
                    yield notificationTools.searchSbtetCirculars(q);
                }
                case "getMyProfile" -> profileTools.getMyProfile();
                case "createStudentComplaint" -> {
                    String subj = args.path("subject").asText("Student Complaint");
                    String desc = args.path("description").asText("");
                    yield actionTools.createStudentComplaint(subj, desc);
                }
                case "requestHodMeeting" -> {
                    String r = args.path("reason").asText("Academic guidance");
                    yield actionTools.requestHodMeeting(r);
                }
                case "searchSbtetRegulations" -> {
                    String q = args.has("query") ? args.path("query").asText("") : "";
                    yield Map.of("regulations", ragService.searchRegulations(q));
                }
                default -> Map.of("error", "Unknown tool: " + name);
            };
        } catch (Exception ex) {
            return Map.of("error", "Tool execution error: " + ex.getMessage());
        }
    }

    /**
     * Declares official function signatures for the Universal Agent.
     */
    private List<Map<String, Object>> buildToolDeclarations() {
        return List.of(
            Map.of(
                "name", "getMyAttendance",
                "description", "Retrieves the authenticated student's official attendance records including working days conducted, present days, absent days, current standing percentage, and detention risk.",
                "parameters", Map.of("type", "OBJECT", "properties", Map.of())
            ),
            Map.of(
                "name", "getAttendanceHistory",
                "description", "Retrieves attendance progression history snapshots over time.",
                "parameters", Map.of("type", "OBJECT", "properties", Map.of())
            ),
            Map.of(
                "name", "calculateAttendanceTarget",
                "description", "Calculates how many consecutive classes must be attended to reach a target percentage (e.g. 75%), or how many classes can be safely missed if currently above.",
                "parameters", Map.of(
                    "type", "OBJECT",
                    "properties", Map.of(
                        "targetPercentage", Map.of("type", "INTEGER", "description", "The target attendance percentage, default 75")
                    )
                )
            ),
            Map.of(
                "name", "getMyConsolidatedResults",
                "description", "Retrieves the student's complete consolidated diploma examination marks, CGPA, passed subjects, and active backlogs.",
                "parameters", Map.of("type", "OBJECT", "properties", Map.of())
            ),
            Map.of(
                "name", "getMySemesterResults",
                "description", "Retrieves semester-wise examination results for a specified semester.",
                "parameters", Map.of(
                    "type", "OBJECT",
                    "properties", Map.of(
                        "semester", Map.of("type", "STRING", "description", "Semester code, e.g. '1SEM', '5SEM'")
                    )
                )
            ),
            Map.of(
                "name", "getMyFeeStatus",
                "description", "Retrieves examination fee payment status, challan numbers, and fee receipts.",
                "parameters", Map.of("type", "OBJECT", "properties", Map.of())
            ),
            Map.of(
                "name", "getMyHallTicket",
                "description", "Retrieves examination schedule, exam center, and hall ticket availability guidance.",
                "parameters", Map.of("type", "OBJECT", "properties", Map.of())
            ),
            Map.of(
                "name", "getMyNotifications",
                "description", "Retrieves the student's personalized college and department notifications.",
                "parameters", Map.of("type", "OBJECT", "properties", Map.of())
            ),
            Map.of(
                "name", "searchSbtetCirculars",
                "description", "Searches official State Board of Technical Education and Training (SBTET) circulars and notifications.",
                "parameters", Map.of(
                    "type", "OBJECT",
                    "properties", Map.of(
                        "query", Map.of("type", "STRING", "description", "Keywords like 'exam', 'timetable', 'fee', 'results'")
                    )
                )
            ),
            Map.of(
                "name", "getMyProfile",
                "description", "Retrieves the student's full verified profile details (PIN, college, branch, scheme, semester, CGPA).",
                "parameters", Map.of("type", "OBJECT", "properties", Map.of())
            ),
            Map.of(
                "name", "createStudentComplaint",
                "description", "Files an official student grievance or complaint with the department.",
                "parameters", Map.of(
                    "type", "OBJECT",
                    "required", List.of("subject", "description"),
                    "properties", Map.of(
                        "subject", Map.of("type", "STRING", "description", "Brief subject of the complaint"),
                        "description", Map.of("type", "STRING", "description", "Detailed description of the issue")
                    )
                )
            ),
            Map.of(
                "name", "requestHodMeeting",
                "description", "Requests a formal appointment or meeting with the Department Head (HOD).",
                "parameters", Map.of(
                    "type", "OBJECT",
                    "properties", Map.of(
                        "reason", Map.of("type", "STRING", "description", "Reason for meeting request")
                    )
                )
            ),
            Map.of(
                "name", "searchSbtetRegulations",
                "description", "Retrieves official Telangana State Board of Technical Education and Training (SBTET) Academic Regulations (C21/C24), condonation bylaws, credit promotion rules, revaluation deadlines, and grading standards.",
                "parameters", Map.of(
                    "type", "OBJECT",
                    "properties", Map.of(
                        "query", Map.of("type", "STRING", "description", "Keywords like 'condonation', 'promotion', 'detention', 'backlogs', 'pass marks', 'revaluation'")
                    )
                )
            )
        );
    }

    /**
     * High-reliability fallback that directly queries database services when API is unreachable.
     */
    private AgentResponse executeOfflineFallback(String query, List<String> toolsInvoked) {
        String lower = query.toLowerCase();

        if (lower.contains("attendance") || lower.contains("present") || lower.contains("absent") || lower.contains("detention") || lower.contains("percentage")) {
            toolsInvoked.add("getMyAttendance");
            Map<String, Object> att = attendanceTools.getMyAttendance();

            if ("NO_RECORDS".equals(att.get("status"))) {
                return new AgentResponse("Your attendance records are not yet synchronized for the current semester. Please verify in the Attendance Register.", toolsInvoked);
            }

            double standing = (double) att.getOrDefault("currentStandingPercentage", 0.0);
            double examPer = (double) att.getOrDefault("examEligibilityPercentage", 0.0);
            int present = (int) att.getOrDefault("presentDays", 0);
            int working = (int) att.getOrDefault("workingDaysConducted", 0);
            boolean detention = (boolean) att.getOrDefault("isDetentionRisk", false);

            StringBuilder sb = new StringBuilder();
            sb.append("### Official SBTET Attendance Status\n\n");
            sb.append(String.format("- **Current Standing Attendance:** `%.2f%%` (%d present / %d conducted days)\n", standing, present, working));
            sb.append(String.format("- **Exam Eligibility:** `%.2f%%` (Threshold: 75.00%%)\n", examPer));
            if (detention) {
                sb.append("- **Status:** âš ï¸ **Below 75% Cutoff (Detention Risk)**\n\n");
            } else {
                sb.append("- **Status:** âœ… **Good Standing (Above 75% Cutoff)**\n\n");
            }
            sb.append("You can ask: *'How many classes must I attend to reach 75%?'* for a detailed target calculation.");
            return new AgentResponse(sb.toString(), toolsInvoked);
        }

        if (lower.contains("result") || lower.contains("mark") || lower.contains("cgpa") || lower.contains("backlog") || lower.contains("grade")) {
            toolsInvoked.add("getMyConsolidatedResults");
            Map<String, Object> res = resultTools.getMyConsolidatedResults();
            double cgpa = (double) res.getOrDefault("cgpa", 0.0);
            int backlogs = (int) res.getOrDefault("totalBacklogs", 0);

            return new AgentResponse(String.format(
                "### Official Academic Results\n\n- **Student PIN:** `%s`\n- **Cumulative CGPA:** `%.2f`\n- **Active Backlogs:** `%d`\n- **Status:** %s\n\nFor subject-wise breakdown, open the Results Statement module.",
                res.get("studentPin"), cgpa, backlogs, (backlogs == 0 ? "âœ… All Subjects Cleared" : "âš ï¸ Has Active Backlogs")
            ), toolsInvoked);
        }

        if (lower.contains("fee") || lower.contains("challan") || lower.contains("payment") || lower.contains("receipt")) {
            toolsInvoked.add("getMyFeeStatus");
            Map<String, Object> fee = feeTools.getMyFeeStatus();
            return new AgentResponse("### Examination Fee Status\n\n" +
                "- **Student PIN:** `" + fee.get("studentPin") + "`\n" +
                "- **Semester:** `" + fee.get("semester") + "`\n" +
                "- **Guidance:** " + fee.get("guidance"), toolsInvoked);
        }

        if (lower.contains("circular") || lower.contains("notice") || lower.contains("announcement") || lower.contains("update")) {
            toolsInvoked.add("searchSbtetCirculars");
            Map<String, Object> circ = notificationTools.searchSbtetCirculars("");
            return new AgentResponse("### SBTET Official Circulars\n\n" +
                "Active circulars and exam schedules are regularly updated from the SBTET Telangana master portal. Visit the Circulars tab to download official PDFs.", toolsInvoked);
        }

        if (lower.contains("profile") || lower.contains("who am i") || lower.contains("my details") || lower.contains("college")) {
            toolsInvoked.add("getMyProfile");
            Map<String, Object> p = profileTools.getMyProfile();
            return new AgentResponse(String.format(
                "### Student Profile\n\n- **Name:** %s\n- **PIN:** `%s`\n- **College:** %s (%s)\n- **Branch:** %s (%s)\n- **Scheme:** %s | **Semester:** %s",
                p.get("fullName"), p.get("pin"), p.get("collegeName"), p.get("collegeCode"), p.get("branchName"), p.get("branchCode"), p.get("schemeCode"), p.get("currentSemester")
            ), toolsInvoked);
        }

        return new AgentResponse(
            "Namaste! I am your POLYCONNECT AI Student Assistant. You can ask me:\n\n" +
            "1. *'How much is my attendance?'*\n" +
            "2. *'How many classes must I attend to reach 75%?'*\n" +
            "3. *'Show my latest semester results and CGPA'*\n" +
            "4. *'What is my fee status?'*\n" +
            "5. *'Check SBTET circulars'* or ask any diploma subject concept (C, Java, Python, Math, DBMS)!",
            toolsInvoked
        );
    }
}
