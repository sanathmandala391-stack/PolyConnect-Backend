package com.polyconnect.ai.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.polyconnect.ai.rag.RagService;
import com.polyconnect.ai.security.StudentContext;
import com.polyconnect.ai.tools.*;
import com.polyconnect.integration.ai.GroqChatModelFactory;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatLanguageModel;
import dev.langchain4j.model.chat.request.json.JsonObjectSchema;
import dev.langchain4j.model.output.Response;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.*;

@Component
public class UniversalStudentAgent {

    private static final Logger log = LoggerFactory.getLogger(UniversalStudentAgent.class);
    private static final int MAX_TOOL_ROUNDS = 3;
    private static final double CHAT_TEMPERATURE = 0.2;
    private static final int CHAT_MAX_COMPLETION_TOKENS = 2048;
    private static final List<ToolSpecification> TOOL_SPECIFICATIONS = buildToolSpecifications();

    private final AttendanceTools attendanceTools;
    private final ResultTools resultTools;
    private final HallTicketTools hallTicketTools;
    private final FeeTools feeTools;
    private final NotificationTools notificationTools;
    private final StudentProfileTools profileTools;
    private final AcademicTools academicTools;
    private final StudentActionTools actionTools;
    private final RagService ragService;

    private final GroqChatModelFactory groqFactory;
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
            GroqChatModelFactory groqFactory,
            ObjectMapper objectMapper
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
        this.groqFactory = groqFactory;
        this.objectMapper = objectMapper;
    }

    public AgentResponse execute(String userMessage, List<Map<String, String>> conversationHistory) {
        return execute(userMessage, null, conversationHistory);
    }

    /**
     * Executes the user query through the Universal Agent:
     * 1) Pre-fetches matching personal/SBTET tool context locally (~50-200ms) so Groq answers in ONE fast round-trip instead of two.
     * 2) Uses LangChain4j OpenAiChatModel against Groq (openai/gpt-oss-120b) with tool-calling support.
     */
    public AgentResponse execute(String userMessage, String attachmentText, List<Map<String, String>> conversationHistory) {
        List<String> toolsInvoked = new ArrayList<>();

        // Pre-fetch verified portal data for clear intents so Groq answers in 1 round-trip instead of 2
        String contextualQuery = buildContextualQuery(userMessage, conversationHistory);
        Map<String, Object> prefetchedContext = prefetchIntentContext(contextualQuery, toolsInvoked);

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

        if (!groqFactory.isConfigured()) {
            return executeOfflineFallback(contextualQuery, toolsInvoked);
        }

        try {
            List<ChatMessage> messages = new ArrayList<>();
            messages.add(SystemMessage.from(AgentSystemPrompt.SYSTEM_PROMPT));

            if (conversationHistory != null) {
                for (Map<String, String> prev : conversationHistory) {
                    if (prev == null) continue;
                    String content = prev.get("content");
                    if (content == null || content.isBlank()) continue;
                    if ("user".equalsIgnoreCase(prev.get("role"))) {
                        messages.add(UserMessage.from(content));
                    } else {
                        messages.add(AiMessage.from(content));
                    }
                }
            }

            messages.add(UserMessage.from(effectiveUserMessage));

            ChatLanguageModel chatModel = groqFactory.getModel(CHAT_TEMPERATURE, CHAT_MAX_COMPLETION_TOKENS);

            if (!prefetchedContext.isEmpty()) {
                Response<AiMessage> response = chatModel.generate(messages);
                String text = extractReplyText(response);
                if (!text.isBlank()) {
                    return new AgentResponse(text, toolsInvoked);
                }
            } else {
                for (int round = 0; round < MAX_TOOL_ROUNDS; round++) {
                    boolean allowTools = (round < MAX_TOOL_ROUNDS - 1);
                    Response<AiMessage> response = allowTools
                            ? chatModel.generate(messages, TOOL_SPECIFICATIONS)
                            : chatModel.generate(messages);

                    AiMessage aiMessage = response != null ? response.content() : null;
                    if (aiMessage == null) break;

                    if (aiMessage.hasToolExecutionRequests()) {
                        messages.add(aiMessage);
                        for (ToolExecutionRequest req : aiMessage.toolExecutionRequests()) {
                            String fnName = req.name();
                            if (!toolsInvoked.contains(fnName)) {
                                toolsInvoked.add(fnName);
                            }
                            JsonNode fnArgs = parseToolArguments(req.arguments());
                            Map<String, Object> toolResult = dispatchTool(fnName, fnArgs);
                            String serializedResult = objectMapper.writeValueAsString(toolResult);
                            messages.add(ToolExecutionResultMessage.from(req, serializedResult));
                        }
                        continue;
                    }

                    String text = groqFactory.cleanReplyText(aiMessage.text());
                    if (!text.isBlank()) {
                        return new AgentResponse(text, toolsInvoked);
                    }
                    break;
                }
            }
        } catch (Exception ex) {
            log.warn("Groq model {} encountered issue: {}", groqFactory.getModelName(), ex.getMessage());
        }

        return executeOfflineFallback(contextualQuery, toolsInvoked);
    }

    private String extractReplyText(Response<AiMessage> response) {
        if (response == null || response.content() == null) {
            return "";
        }
        return groqFactory.cleanReplyText(response.content().text());
    }

    private JsonNode parseToolArguments(String rawArguments) {
        if (rawArguments == null || rawArguments.isBlank()) {
            return objectMapper.createObjectNode();
        }
        try {
            return objectMapper.readTree(rawArguments);
        } catch (Exception ex) {
            return objectMapper.createObjectNode();
        }
    }

    /**
     * Merges short follow-up questions (e.g. "for c-21", "and leaves?") with the previous user message
     * so RAG chunk search and intent pre-fetching retain the prior topic.
     */
    private String buildContextualQuery(String userMessage, List<Map<String, String>> history) {
        String current = userMessage != null ? userMessage.trim() : "";
        if (current.isBlank() || history == null || history.isEmpty()) return current;

        String[] words = current.split("\\s+");
        String lower = current.toLowerCase();
        boolean isShortFollowUp = words.length <= 4
                || lower.startsWith("for ")
                || lower.startsWith("what about ")
                || lower.startsWith("how about ")
                || lower.startsWith("and ");
        if (!isShortFollowUp) return current;

        String prevUser = "";
        for (int i = history.size() - 1; i >= 0; i--) {
            Map<String, String> h = history.get(i);
            if ("user".equalsIgnoreCase(h.get("role")) && h.get("content") != null && !h.get("content").isBlank()) {
                prevUser = h.get("content").trim();
                break;
            }
        }
        if (prevUser.isBlank()) return current;

        // If switching scheme (e.g. previous "c-24 exception rules" -> now "for c-21"), swap out old scheme token
        if (lower.matches(".*\\bc-?21\\b.*")) {
            prevUser = prevUser.replaceAll("(?i)\\bc-?24\\b", "").trim();
        } else if (lower.matches(".*\\bc-?24\\b.*")) {
            prevUser = prevUser.replaceAll("(?i)\\bc-?21\\b", "").trim();
        }
        return (prevUser + " " + current).replaceAll("\\s+", " ").trim();
    }

    /**
     * Pre-executes read-only portal tools locally before calling the LLM so common student queries
     * resolve in a single LLM call instead of two sequential round-trips.
     */
    private Map<String, Object> prefetchIntentContext(String userMessage, List<String> toolsInvoked) {
        Map<String, Object> data = new LinkedHashMap<>();
        if (userMessage == null || userMessage.isBlank()) return data;
        String lower = userMessage.toLowerCase();

        try {
            if (lower.contains("attendance") || lower.contains("present") || lower.contains("absent")
                    || lower.contains("detention") || lower.contains("75") || lower.contains("classes")
                    || lower.contains("leave") || lower.contains("1.111")) {
                toolsInvoked.add("getMyAttendance");
                data.put("attendance", attendanceTools.getMyAttendance());
                toolsInvoked.add("calculateAttendanceTarget");
                data.put("attendanceTarget75", attendanceTools.calculateAttendanceTarget(75));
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

    private static ToolSpecification noArgTool(String name, String description) {
        return ToolSpecification.builder()
                .name(name)
                .description(description)
                .build();
    }

    private static List<ToolSpecification> buildToolSpecifications() {
        List<ToolSpecification> specs = new ArrayList<>();

        specs.add(noArgTool(
                "getMyAttendance",
                "Retrieves the authenticated student's live official attendance percentages (Standing % and Exam Eligibility %), working days, present days, absent days, and detention risk."
        ));

        specs.add(noArgTool(
                "getAttendanceHistory",
                "Retrieves historical daily/monthly attendance snapshots to inspect attendance trend over time."
        ));

        specs.add(ToolSpecification.builder()
                .name("calculateAttendanceTarget")
                .description("Calculates exact number of classes to attend consecutively to reach a target percentage (default 75%), or how many classes can be safely missed.")
                .parameters(JsonObjectSchema.builder()
                        .addIntegerProperty("targetPercentage", "Target attendance percentage, e.g. 75 or 65")
                        .build())
                .build());

        specs.add(noArgTool(
                "getMyConsolidatedResults",
                "Retrieves student's cumulative CGPA, backlogs count, semester breakdown, and failed/latest semester subjects."
        ));

        specs.add(ToolSpecification.builder()
                .name("getMySemesterResults")
                .description("Retrieves student's examination marks and grades for a specific semester.")
                .parameters(JsonObjectSchema.builder()
                        .addStringProperty("semester", "Semester code e.g. 1SEM, 3SEM, 5SEM")
                        .build())
                .build());

        specs.add(noArgTool(
                "getMyHallTicket",
                "Checks active exam schedules and hall ticket availability for the student."
        ));

        specs.add(noArgTool(
                "getMyFeeStatus",
                "Retrieves student's examination fee sessions and challan status."
        ));

        specs.add(noArgTool(
                "getMyNotifications",
                "Retrieves student's unread alerts and recent portal notifications."
        ));

        specs.add(ToolSpecification.builder()
                .name("searchSbtetCirculars")
                .description("Searches latest official SBTET Telangana circulars, exam time tables, and notices.")
                .parameters(JsonObjectSchema.builder()
                        .addStringProperty("query", "Search keyword e.g. exam fee, timetable, results")
                        .build())
                .build());

        specs.add(noArgTool(
                "getMyProfile",
                "Retrieves the authenticated student's verified college, branch, scheme, PIN, semester, and academic summary."
        ));

        specs.add(ToolSpecification.builder()
                .name("getDiplomaCurriculumGuidance")
                .description("Retrieves SBTET C21/C24 curriculum standards and board exam writing guidance.")
                .parameters(JsonObjectSchema.builder()
                        .addStringProperty("subjectCode", "Subject code or name")
                        .addStringProperty("topic", "Academic topic")
                        .build())
                .build());

        specs.add(ToolSpecification.builder()
                .name("createStudentComplaint")
                .description("Submits an official academic complaint or grievance to the student's Department HOD. Only call when student explicitly asks to submit a complaint.")
                .parameters(JsonObjectSchema.builder()
                        .addStringProperty("subject", "Complaint subject")
                        .addStringProperty("description", "Complaint details")
                        .required("subject", "description")
                        .build())
                .build());

        specs.add(ToolSpecification.builder()
                .name("requestHodMeeting")
                .description("Files an appointment request with the student's Department HOD.")
                .parameters(JsonObjectSchema.builder()
                        .addStringProperty("reason", "Reason for meeting with HOD")
                        .required("reason")
                        .build())
                .build());

        specs.add(ToolSpecification.builder()
                .name("searchSbtetRegulations")
                .description("Searches real fetched SBTET circulars, portal announcements, student notifications, certificate updates, and exam sessions. Never invent rules outside these chunks.")
                .parameters(JsonObjectSchema.builder()
                        .addStringProperty("query", "Keywords to search inside live SBTET circulars, announcements, and notifications")
                        .required("query")
                        .build())
                .build());

        return Collections.unmodifiableList(specs);
    }

    private AgentResponse executeOfflineFallback(String userMessage, List<String> toolsInvoked) {
        String lower = userMessage != null ? userMessage.toLowerCase() : "";

        if (lower.contains("attendance") || lower.contains("present") || lower.contains("absent")
                || lower.contains("detention") || lower.contains("percentage")
                || lower.contains("leave") || lower.contains("75") || lower.contains("1.111")
                || lower.matches(".*\\bwhy\\s+\\d+(?:\\.\\d+)?%?.*")) {
            toolsInvoked.add("calculateAttendanceTarget");
            Map<String, Object> target = attendanceTools.calculateAttendanceTarget(75);
            if (target.containsKey("error")) {
                return new AgentResponse("Your attendance details are not updated yet for this semester. Please open View Attendance to refresh them.", toolsInvoked);
            }
            Object replyObj;
            if (lower.contains("why")) {
                replyObj = target.get("whyStandingAdvice");
            } else if (lower.contains("leave") || lower.contains("miss") || lower.contains("skip") || lower.contains("bunk")) {
                replyObj = target.get("leaveAdvice");
            } else if (lower.contains("reach") || lower.contains("75") || lower.contains("need") || lower.contains("how many") || lower.contains("1.111")) {
                replyObj = target.get("targetAdvice");
            } else {
                replyObj = target.get("statusSummary");
            }
            if (replyObj != null) {
                return new AgentResponse(replyObj.toString(), toolsInvoked);
            }
        }

        if (lower.contains("result") || lower.contains("mark") || lower.contains("cgpa") || lower.contains("backlog") || lower.contains("grade")) {
            toolsInvoked.add("getMyConsolidatedResults");
            Map<String, Object> res = resultTools.getMyConsolidatedResults();
            double cgpa = (double) res.getOrDefault("cgpa", 0.0);
            int backlogs = (int) res.getOrDefault("totalBacklogs", 0);

            return new AgentResponse(String.format(
                "### Your Exam Results\n\n- **PIN:** `%s`\n- **Overall Score (CGPA):** `%.2f`\n- **Failed Subjects (Backlogs):** `%d`\n- **Status:** %s\n\nOpen the Results page to see marks for each subject.",
                res.get("studentPin"), cgpa, backlogs, (backlogs == 0 ? "All subjects passed!" : "Some subjects still need to be cleared")
            ), toolsInvoked);
        }

        if (lower.contains("fee") || lower.contains("challan") || lower.contains("payment") || lower.contains("receipt")) {
            toolsInvoked.add("getMyFeeStatus");
            Map<String, Object> fee = feeTools.getMyFeeStatus();
            return new AgentResponse("### Your Exam Fee Status\n\n" +
                "- **PIN:** `" + fee.get("studentPin") + "`\n" +
                "- **Semester:** `" + fee.get("semester") + "`\n" +
                "- **Info:** " + fee.get("guidance"), toolsInvoked);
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
            return "SBTET Rule (18-11-2026): To pass the C-24 Diploma, you must finish all 120 out of 120 credits. No credits can be skipped or excused.";
        }
        if ("C21-Promotion-Rules".equals(category)) {
            return "SBTET C-21 Rules (04-07-2023): To move to the next year, you need 25 credits up to 2nd Sem, 75 credits up to 4th Sem, and 75% attendance (65% with a medical letter).";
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
