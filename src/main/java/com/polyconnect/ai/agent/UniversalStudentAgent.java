package com.polyconnect.ai.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.polyconnect.ai.rag.RagService;
import com.polyconnect.ai.security.StudentContext;
import com.polyconnect.ai.tools.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

@Component
public class UniversalStudentAgent {

    private static final Logger log = LoggerFactory.getLogger(UniversalStudentAgent.class);
    private static final List<Map<String, Object>> TOOL_DECLARATIONS = buildToolDeclarations();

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
    private final AtomicReference<String> workingModelCache = new AtomicReference<>();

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
            @Value("${polyconnect.gemini.model:gemini-3.5-flash-lite}") String defaultModel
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
        this.defaultModel = (defaultModel != null && !defaultModel.isBlank()) ? defaultModel.trim() : "gemini-3.5-flash-lite";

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
     * Executes the user query through the Universal Agent:
     * 1) Pre-fetches matching personal/SBTET tool context locally (~50-200ms) so Gemini answers in ONE fast round-trip instead of two.
     * 2) Remembers the verified fast Gemini model to eliminate repeated 404 fallbacks.
     */
    public AgentResponse execute(String userMessage, String attachmentText, List<Map<String, String>> conversationHistory) {
        List<String> toolsInvoked = new ArrayList<>();
        String effectiveKey = (this.apiKey != null && !this.apiKey.isBlank()) ? this.apiKey : System.getenv("GEMINI_API_KEY");

        // Pre-fetch verified portal data for clear intents so Gemini answers in 1 round-trip instead of 2
        Map<String, Object> prefetchedContext = prefetchIntentContext(userMessage, toolsInvoked);

        StringBuilder effectiveMsgBuilder = new StringBuilder(userMessage != null ? userMessage : "");
        if (attachmentText != null && !attachmentText.isBlank()) {
            String cleanText = attachmentText.length() > 5000 ? attachmentText.substring(0, 5000) + "\n...[truncated]" : attachmentText;
            effectiveMsgBuilder.append("\n\n--- [ATTACHED STUDY MATERIAL / DOCUMENT CONTENT] ---\n")
                    .append(cleanText)
                    .append("\n-------------------------------------------------");
        }
        if (!prefetchedContext.isEmpty()) {
            try {
                effectiveMsgBuilder.append("\n\n--- [LIVE VERIFIED POLYCONNECT PORTAL DATA FOR THIS STUDENT] ---\n")
                        .append(objectMapper.writeValueAsString(prefetchedContext))
                        .append("\n----------------------------------------------------------------");
            } catch (Exception ignored) {}
        }

        String effectiveUserMessage = effectiveMsgBuilder.toString();

        if (effectiveKey == null || effectiveKey.isBlank()) {
            return executeOfflineFallback(effectiveUserMessage, toolsInvoked);
        }

        try {
            List<Map<String, Object>> contents = new ArrayList<>();

            if (conversationHistory != null) {
                for (Map<String, String> prev : conversationHistory) {
                    String role = "user".equalsIgnoreCase(prev.get("role")) ? "user" : "model";
                    contents.add(Map.of(
                        "role", role,
                        "parts", List.of(Map.of("text", prev.get("content")))
                    ));
                }
            }

            contents.add(Map.of(
                "role", "user",
                "parts", List.of(Map.of("text", effectiveUserMessage))
            ));

            Map<String, Object> generationConfig = Map.of(
                "temperature", 0.25,
                "maxOutputTokens", 900
            );

            Map<String, Object> requestBody = new HashMap<>();
            requestBody.put("systemInstruction", Map.of(
                "parts", List.of(Map.of("text", AgentSystemPrompt.SYSTEM_PROMPT))
            ));
            requestBody.put("contents", contents);
            requestBody.put("generationConfig", generationConfig);
            // Attach tool declarations only if pre-fetch didn't already satisfy the query or for actions
            if (prefetchedContext.isEmpty()) {
                requestBody.put("tools", List.of(Map.of("functionDeclarations", TOOL_DECLARATIONS)));
            }

            List<String> candidateModels = buildOrderedCandidateModels();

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
                    workingModelCache.compareAndSet(null, model);

                    JsonNode root = objectMapper.readTree(responseBody);
                    JsonNode candidates = root.path("candidates");
                    if (!candidates.isArray() || candidates.isEmpty()) continue;

                    JsonNode parts = candidates.get(0).path("content").path("parts");
                    if (!parts.isArray() || parts.isEmpty()) continue;

                    boolean hadFunctionCall = false;
                    for (JsonNode part : parts) {
                        if (part.has("functionCall")) {
                            hadFunctionCall = true;
                            String fnName = part.path("functionCall").path("name").asText();
                            JsonNode fnArgs = part.path("functionCall").path("args");
                            if (!toolsInvoked.contains(fnName)) toolsInvoked.add(fnName);

                            Map<String, Object> toolResult = dispatchTool(fnName, fnArgs);

                            contents.add(Map.of(
                                "role", "model",
                                "parts", List.of(Map.of("functionCall", part.path("functionCall")))
                            ));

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
                        Map<String, Object> finalRequestBody = new HashMap<>();
                        finalRequestBody.put("systemInstruction", Map.of(
                            "parts", List.of(Map.of("text", AgentSystemPrompt.SYSTEM_PROMPT))
                        ));
                        finalRequestBody.put("contents", contents);
                        finalRequestBody.put("generationConfig", generationConfig);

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
                        String text = parts.get(0).path("text").asText();
                        if (text != null && !text.isBlank()) {
                            return new AgentResponse(text, toolsInvoked);
                        }
                    }
                } catch (Exception ex) {
                    if (model.equals(workingModelCache.get())) {
                        workingModelCache.compareAndSet(model, null);
                    }
                    log.warn("Gemini model {} encountered issue: {}", model, ex.getMessage());
                }
            }
        } catch (Exception ex) {
            log.error("Universal agent execution error: {}", ex.getMessage());
        }

        return executeOfflineFallback(userMessage, toolsInvoked);
    }

    private List<String> buildOrderedCandidateModels() {
        LinkedHashSet<String> set = new LinkedHashSet<>();
        String cached = workingModelCache.get();
        if (cached != null && !cached.isBlank()) set.add(cached);
        set.add(this.defaultModel);
        set.add("gemini-3.5-flash-lite");
        set.add("gemini-flash-lite-latest");
        set.add("gemini-3.5-flash");
        set.add("gemini-3.8-flash");
        set.add("gemini-flash-latest");
        return new ArrayList<>(set);
    }

    /**
     * Pre-executes read-only portal tools locally before calling Gemini so common student queries
     * resolve in a single Gemini call instead of two sequential LLM round-trips.
     */
    private Map<String, Object> prefetchIntentContext(String userMessage, List<String> toolsInvoked) {
        Map<String, Object> data = new LinkedHashMap<>();
        if (userMessage == null || userMessage.isBlank()) return data;
        String lower = userMessage.toLowerCase();

        try {
            if (lower.contains("attendance") || lower.contains("present") || lower.contains("absent")
                    || lower.contains("detention") || lower.contains("75%") || lower.contains("classes")) {
                toolsInvoked.add("getMyAttendance");
                data.put("attendance", attendanceTools.getMyAttendance());
                if (lower.contains("reach") || lower.contains("miss") || lower.contains("75")
                        || lower.contains("how many class") || lower.contains("target")) {
                    toolsInvoked.add("calculateAttendanceTarget");
                    data.put("attendanceTarget75", attendanceTools.calculateAttendanceTarget(75));
                }
                if (lower.contains("history") || lower.contains("trend") || lower.contains("month")) {
                    toolsInvoked.add("getAttendanceHistory");
                    data.put("attendanceHistory", attendanceTools.getAttendanceHistory());
                }
            }

            if (lower.contains("condonation") || lower.contains("regulation") || lower.contains("backlog")
                    || lower.contains("promotion") || lower.contains("revaluation") || lower.contains("rule")
                    || lower.contains("c24") || lower.contains("c-24") || lower.contains("c21") || lower.contains("c-21")
                    || lower.contains("passing mark") || lower.contains("exception") || lower.contains("exemption")
                    || lower.contains("exempt") || lower.contains("credit") || lower.contains("120")
                    || lower.contains("diploma") || lower.contains("eligibility") || lower.contains("cgpa")
                    || lower.contains("sgpa") || lower.contains("percentage") || lower.contains("industrial")
                    || lower.contains("swayam") || lower.contains("nptel") || lower.contains("detained")
                    || lower.contains("readmission") || lower.contains("waiver") || lower.contains("minor")
                    || lower.contains("circular") || lower.contains("notification") || lower.contains("notice")
                    || lower.contains("announcement") || lower.contains("update") || lower.contains("exam")
                    || lower.contains("certificate") || lower.contains("bonafide") || lower.contains("timetable")
                    || lower.contains("schedule") || lower.contains("sbtet")) {
                Long studentId = null;
                Long collegeId = null;
                try {
                    studentId = StudentContext.getCurrentStudentIdOrNull();
                    var st = StudentContext.getScopedStudent();
                    if (st != null && st.getCollege() != null) {
                        collegeId = st.getCollege().getId();
                    }
                } catch (Exception ignored) {}
                toolsInvoked.add("searchSbtetChunks");
                data.put("sbtetVerifiedChunks", ragService.searchSbtetChunks(userMessage, studentId, collegeId));
            }

            if (lower.contains("result") || lower.contains("cgpa") || lower.contains("sgpa")
                    || lower.contains("marks") || lower.contains("grade") || lower.contains("backlog")) {
                toolsInvoked.add("getMyConsolidatedResults");
                data.put("results", resultTools.getMyConsolidatedResults());
            }

            if (lower.contains("hall ticket") || lower.contains("hallticket") || lower.contains("exam center")) {
                toolsInvoked.add("getMyHallTicket");
                data.put("hallTicket", hallTicketTools.getMyHallTicket());
            }

            if (lower.contains("fee") || lower.contains("challan") || lower.contains("payment") || lower.contains("receipt")) {
                toolsInvoked.add("getMyFeeStatus");
                data.put("feeStatus", feeTools.getMyFeeStatus());
            }

            if (lower.contains("circular") || lower.contains("notification") || lower.contains("notice")) {
                if (lower.contains("circular") || lower.contains("sbtet")) {
                    toolsInvoked.add("searchSbtetCirculars");
                    data.put("sbtetCirculars", notificationTools.searchSbtetCirculars(""));
                }
                if (lower.contains("notification") || lower.contains("alert")) {
                    toolsInvoked.add("getMyNotifications");
                    data.put("myNotifications", notificationTools.getMyNotifications());
                }
            }

            if (lower.contains("profile") || lower.contains("my details") || lower.contains("who am i")
                    || lower.contains("my pin") || lower.contains("my college") || lower.contains("my branch")) {
                toolsInvoked.add("getMyProfile");
                data.put("profile", profileTools.getMyProfile());
            }
        } catch (Exception ex) {
            log.warn("Intent pre-fetch warning: {}", ex.getMessage());
        }
        return data;
    }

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
                case "getMyHallTicket" -> hallTicketTools.getMyHallTicket();
                case "getMyFeeStatus" -> feeTools.getMyFeeStatus();
                case "getMyNotifications" -> notificationTools.getMyNotifications();
                case "searchSbtetCirculars" -> {
                    String q = args.has("query") ? args.path("query").asText("") : "";
                    yield notificationTools.searchSbtetCirculars(q);
                }
                case "getMyProfile" -> profileTools.getMyProfile();
                case "getDiplomaCurriculumGuidance" -> {
                    String sub = args.has("subjectCode") ? args.path("subjectCode").asText("") : "";
                    String top = args.has("topic") ? args.path("topic").asText("") : "";
                    yield academicTools.getDiplomaCurriculumGuidance(sub, top);
                }
                case "createStudentComplaint" -> {
                    String sub = args.has("subject") ? args.path("subject").asText("Academic Complaint") : "Academic Complaint";
                    String desc = args.has("description") ? args.path("description").asText("") : "";
                    yield actionTools.createStudentComplaint(sub, desc);
                }
                case "requestHodMeeting" -> {
                    String reason = args.has("reason") ? args.path("reason").asText("Academic Guidance") : "Academic Guidance";
                    yield actionTools.requestHodMeeting(reason);
                }
                case "searchSbtetRegulations" -> {
                    String q = args.has("query") ? args.path("query").asText("") : "";
                    Long sid = StudentContext.getCurrentStudentIdOrNull();
                    var st = StudentContext.getScopedStudent();
                    Long cid = (st != null && st.getCollege() != null) ? st.getCollege().getId() : null;
                    yield Map.of("sbtetVerifiedChunks", ragService.searchSbtetChunks(q, sid, cid));
                }
                default -> Map.of("error", "Unknown tool: " + name);
            };
        } catch (Exception ex) {
            return Map.of("error", "Failed to execute tool " + name + ": " + ex.getMessage());
        }
    }

    private static List<Map<String, Object>> buildToolDeclarations() {
        List<Map<String, Object>> declarations = new ArrayList<>();

        declarations.add(Map.of(
            "name", "getMyAttendance",
            "description", "Retrieves the authenticated student's live official attendance percentages (Standing % and Exam Eligibility %), working days, present days, absent days, and detention risk.",
            "parameters", Map.of("type", "OBJECT", "properties", Map.of())
        ));

        declarations.add(Map.of(
            "name", "getAttendanceHistory",
            "description", "Retrieves historical daily/monthly attendance snapshots to inspect attendance trend over time.",
            "parameters", Map.of("type", "OBJECT", "properties", Map.of())
        ));

        declarations.add(Map.of(
            "name", "calculateAttendanceTarget",
            "description", "Calculates exact number of classes to attend consecutively to reach a target percentage (default 75%), or how many classes can be safely missed.",
            "parameters", Map.of(
                "type", "OBJECT",
                "properties", Map.of(
                    "targetPercentage", Map.of("type", "INTEGER", "description", "Target attendance percentage, e.g. 75 or 65")
                )
            )
        ));

        declarations.add(Map.of(
            "name", "getMyConsolidatedResults",
            "description", "Retrieves student's cumulative CGPA, backlogs count, semester breakdown, and failed/latest semester subjects.",
            "parameters", Map.of("type", "OBJECT", "properties", Map.of())
        ));

        declarations.add(Map.of(
            "name", "getMySemesterResults",
            "description", "Retrieves student's examination marks and grades for a specific semester.",
            "parameters", Map.of(
                "type", "OBJECT",
                "properties", Map.of(
                    "semester", Map.of("type", "STRING", "description", "Semester code e.g. 1SEM, 3SEM, 5SEM")
                )
            )
        ));

        declarations.add(Map.of(
            "name", "getMyHallTicket",
            "description", "Checks active exam schedules and hall ticket availability for the student.",
            "parameters", Map.of("type", "OBJECT", "properties", Map.of())
        ));

        declarations.add(Map.of(
            "name", "getMyFeeStatus",
            "description", "Retrieves student's examination fee sessions and challan status.",
            "parameters", Map.of("type", "OBJECT", "properties", Map.of())
        ));

        declarations.add(Map.of(
            "name", "getMyNotifications",
            "description", "Retrieves student's unread alerts and recent portal notifications.",
            "parameters", Map.of("type", "OBJECT", "properties", Map.of())
        ));

        declarations.add(Map.of(
            "name", "searchSbtetCirculars",
            "description", "Searches latest official SBTET Telangana circulars, exam time tables, and notices.",
            "parameters", Map.of(
                "type", "OBJECT",
                "properties", Map.of(
                    "query", Map.of("type", "STRING", "description", "Search keyword e.g. exam fee, timetable, results")
                )
            )
        ));

        declarations.add(Map.of(
            "name", "getMyProfile",
            "description", "Retrieves the authenticated student's verified college, branch, scheme, PIN, semester, and academic summary.",
            "parameters", Map.of("type", "OBJECT", "properties", Map.of())
        ));

        declarations.add(Map.of(
            "name", "getDiplomaCurriculumGuidance",
            "description", "Retrieves SBTET C21/C24 curriculum standards and board exam writing guidance.",
            "parameters", Map.of(
                "type", "OBJECT",
                "properties", Map.of(
                    "subjectCode", Map.of("type", "STRING", "description", "Subject code or name"),
                    "topic", Map.of("type", "STRING", "description", "Academic topic")
                )
            )
        ));

        declarations.add(Map.of(
            "name", "createStudentComplaint",
            "description", "Submits an official academic complaint or grievance to the student's Department HOD. Only call when student explicitly asks to submit a complaint.",
            "parameters", Map.of(
                "type", "OBJECT",
                "properties", Map.of(
                    "subject", Map.of("type", "STRING", "description", "Complaint subject"),
                    "description", Map.of("type", "STRING", "description", "Complaint details")
                ),
                "required", List.of("subject", "description")
            )
        ));

        declarations.add(Map.of(
            "name", "requestHodMeeting",
            "description", "Files an appointment request with the student's Department HOD.",
            "parameters", Map.of(
                "type", "OBJECT",
                "properties", Map.of(
                    "reason", Map.of("type", "STRING", "description", "Reason for meeting with HOD")
                ),
                "required", List.of("reason")
            )
        ));

        declarations.add(Map.of(
            "name", "searchSbtetRegulations",
            "description", "Searches real fetched SBTET circulars, portal announcements, student notifications, certificate updates, and exam sessions. Never invent rules outside these chunks.",
            "parameters", Map.of(
                "type", "OBJECT",
                "properties", Map.of(
                    "query", Map.of("type", "STRING", "description", "Keywords to search inside live SBTET circulars, announcements, and notifications")
                ),
                "required", List.of("query")
            )
        ));

        return Collections.unmodifiableList(declarations);
    }

    private AgentResponse executeOfflineFallback(String userMessage, List<String> toolsInvoked) {
        String lower = userMessage != null ? userMessage.toLowerCase() : "";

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
            sb.append(detention
                    ? "- **Status:** Below 75% Cutoff (Detention Risk)\n\n"
                    : "- **Status:** Good Standing (Above 75% Cutoff)\n\n");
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
                res.get("studentPin"), cgpa, backlogs, (backlogs == 0 ? "All Subjects Cleared" : "Has Active Backlogs")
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

        if (lower.contains("circular") || lower.contains("notice") || lower.contains("announcement")
                || lower.contains("update") || lower.contains("rule") || lower.contains("exception")
                || lower.contains("exemption") || lower.contains("credit") || lower.contains("120")
                || lower.contains("c24") || lower.contains("c-24") || lower.contains("c21")
                || lower.contains("promotion") || lower.contains("condonation") || lower.contains("diploma")) {
            Long sid = null;
            Long cid = null;
            try {
                sid = StudentContext.getCurrentStudentIdOrNull();
                var st = StudentContext.getScopedStudent();
                if (st != null && st.getCollege() != null) cid = st.getCollege().getId();
            } catch (Exception ignored) {}
            toolsInvoked.add("searchSbtetChunks");
            List<Map<String, String>> chunks = ragService.searchSbtetChunks(userMessage, sid, cid);
            if (!chunks.isEmpty()) {
                Map<String, String> top = chunks.get(0);
                return new AgentResponse(summarizeChunkTo30Words(userMessage, top), toolsInvoked);
            }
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
            "Ask about your attendance %, 75% target, semester results, CGPA, exam fees, live SBTET circulars, certificates, or diploma subjects.",
            toolsInvoked
        );
    }

    private String summarizeChunkTo30Words(String query, Map<String, String> chunk) {
        String category = chunk.getOrDefault("category", "");
        String content = chunk.getOrDefault("content", "");
        String date = chunk.getOrDefault("date", "");
        if ("C24-Credits-Rule".equals(category)) {
            return "Per SBTET Circular (18-11-2026), earning all 120 out of 120 credits is mandatory for C-24 Diploma completion. There is no credit exception or exemption.";
        }
        String cleaned = content
                .replaceAll("(?i)\\[Official Summary:([^\\]]+)\\]", "$1")
                .replaceAll("(?i)(STATE BOARD OF TECHNICAL|TELANGANA\\s*::|Sir/Madam,?\\s*|File No\\.[^\\n]+|SECRETARY|Digitally signed[^\\n]+)", " ")
                .replaceAll("\\s+", " ")
                .trim();

        String qLower = query != null ? query.toLowerCase().replaceAll("\\bc-(\\d{2})\\b", "c$1") : "";
        String[] tokens = qLower.split("[^a-z0-9]+");
        String bestSentence = "";
        int bestScore = -1;
        for (String s : cleaned.split("(?<=[.!?])\\s+")) {
            String trimmed = s.trim();
            if (trimmed.length() < 20) continue;
            String sLower = trimmed.toLowerCase().replaceAll("\\bc-(\\d{2})\\b", "c$1");
            int sc = 0;
            for (String t : tokens) {
                if (t.length() >= 3 && sLower.contains(t)) sc += 3;
            }
            if (sLower.contains("120") || sLower.contains("mandatory") || sLower.contains("condonation")
                    || sLower.contains("75%") || sLower.contains("65%") || sLower.contains("promoted")) {
                sc += 2;
            }
            if (sc > bestScore) {
                bestScore = sc;
                bestSentence = trimmed;
            }
        }
        String chosen = bestSentence.isBlank() ? cleaned : bestSentence;
        String[] words = chosen.split("\\s+");
        if (words.length > 28) {
            chosen = String.join(" ", Arrays.copyOf(words, 28)) + "...";
        }
        return date.isBlank() ? chosen : chosen + " (Dated " + date + ")";
    }
}
