package com.polyconnect.integration.sbtet;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.polyconnect.exception.SbtetServiceException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

@Component
public class SbtetClient {

    private static final Logger log = LoggerFactory.getLogger(SbtetClient.class);
    private static final long FALLBACK_PIN_SECONDS = 10 * 60;

    private final RestClient restClient;
    private final RestClient fallbackRestClient;
    private final ObjectMapper objectMapper;
    private volatile Instant preferFallbackUntil = Instant.EPOCH;

    public SbtetClient(
        RestClient.Builder restClientBuilder,
        ObjectMapper objectMapper,
        String baseUrl
    ) {
        this(restClientBuilder, objectMapper, baseUrl, "");
    }

    @Autowired
    public SbtetClient(
        @Qualifier("pooledRestClientBuilder") RestClient.Builder restClientBuilder,
        ObjectMapper objectMapper,
        @Value("${polyconnect.sbtet.base-url:https://www.sbtet.telangana.gov.in/api/api}") String baseUrl,
        @Value("${polyconnect.sbtet.fallback-base-url:https://polyconnect-two.vercel.app/api/sbtet-relay}") String fallbackBaseUrl
    ) {
        this.restClient = buildClient(restClientBuilder, baseUrl);
        String trimmedPrimary = baseUrl != null ? baseUrl.trim().replaceAll("/+$", "") : "";
        String trimmedFallback = fallbackBaseUrl != null ? fallbackBaseUrl.trim().replaceAll("/+$", "") : "";
        this.fallbackRestClient = (!trimmedFallback.isEmpty() && !trimmedFallback.equalsIgnoreCase(trimmedPrimary))
            ? buildClient(restClientBuilder, trimmedFallback)
            : null;
        this.objectMapper = objectMapper;
    }

    private static RestClient buildClient(RestClient.Builder builder, String baseUrl) {
        return builder.clone()
            .baseUrl(baseUrl)
            .defaultHeader("User-Agent", "PolyConnect-Backend/1.0")
            .defaultHeader("Accept", "application/json")
            .build();
    }

    private JsonNode executeJsonGet(
        String endpointName,
        String errorMessage,
        Function<RestClient, String> requestCall
    ) {
        boolean fallbackPreferred = fallbackRestClient != null && Instant.now().isBefore(preferFallbackUntil);
        RestClient firstClient = fallbackPreferred ? fallbackRestClient : restClient;
        RestClient secondClient = fallbackPreferred ? restClient : fallbackRestClient;

        Exception firstFailure = null;
        try {
            String raw = requestCall.apply(firstClient);
            if (raw != null && !raw.isBlank()) {
                return parseDoubleEncodedJson(raw);
            }
            firstFailure = new IllegalStateException("Empty response from SBTET URL");
        } catch (Exception ex) {
            firstFailure = ex;
        }

        if (secondClient != null) {
            if (fallbackPreferred) {
                preferFallbackUntil = Instant.EPOCH;
                log.warn(
                    "Preferred SBTET relay {} call failed ({}: {}); retrying primary SBTET URL.",
                    endpointName,
                    firstFailure.getClass().getSimpleName(),
                    firstFailure.getMessage()
                );
            } else {
                log.warn(
                    "Primary SBTET {} call failed ({}: {}); retrying fallback relay URL.",
                    endpointName,
                    firstFailure.getClass().getSimpleName(),
                    firstFailure.getMessage()
                );
            }
            try {
                String secondRaw = requestCall.apply(secondClient);
                if (secondRaw != null && !secondRaw.isBlank()) {
                    JsonNode parsed = parseDoubleEncodedJson(secondRaw);
                    if (!fallbackPreferred) {
                        preferFallbackUntil = Instant.now().plusSeconds(FALLBACK_PIN_SECONDS);
                    }
                    return parsed;
                }
            } catch (Exception secondEx) {
                log.warn(
                    "Secondary SBTET {} call also failed ({}: {}).",
                    endpointName,
                    secondEx.getClass().getSimpleName(),
                    secondEx.getMessage()
                );
            }
        } else {
            log.warn(
                "Primary SBTET {} call failed ({}: {}).",
                endpointName,
                firstFailure.getClass().getSimpleName(),
                firstFailure.getMessage()
            );
        }

        throw new SbtetServiceException(errorMessage);
    }

    /**
     * Fetches attendance report for PIN.
     * Endpoint returns double-encoded JSON with Table (summary), Table1 (calendar), Table2 (month lookup).
     */
    public Map<String, Object> getAttendanceReport(String pin) {
        JsonNode rootNode = executeJsonGet(
            "attendance",
            "SBTET attendance service is temporarily unavailable.",
            client -> client.get()
                .uri(uriBuilder -> uriBuilder
                    .path("/PreExamination/getAttendanceReport")
                    .queryParam("Pin", pin.trim())
                    .build())
                .retrieve()
                .body(String.class)
        );
        return processAttendanceJson(rootNode, pin);
    }

    /**
     * Fetches Semester Results (stateless proxy).
     * Exact confirmed query params: ExamMonthYearId, ExamTypeId=5, Pin, SchemeId, SemYearId, StudentTypeId
     */
    public Map<String, Object> getSemesterResults(int examMonthYearId, String pin, int schemeId, int semYearId, int studentTypeId) {
        JsonNode rootNode = executeJsonGet(
            "semester-results",
            "SBTET result service is temporarily unavailable.",
            client -> client.get()
                .uri(uriBuilder -> uriBuilder
                    .path("/Results/GetStudentWiseReport")
                    .queryParam("ExamMonthYearId", examMonthYearId)
                    .queryParam("ExamTypeId", 5)
                    .queryParam("Pin", pin.trim())
                    .queryParam("SchemeId", schemeId)
                    .queryParam("SemYearId", semYearId)
                    .queryParam("StudentTypeId", studentTypeId > 0 ? studentTypeId : 1)
                    .build())
                .retrieve()
                .body(String.class)
        );
        return processSemesterResultsJson(rootNode);
    }

    /**
     * Fetches Mid Examination Results (stateless proxy).
     * Exact confirmed query params: ExamTypeId (1 or 2), Pin, SchemeId, SemYearId.
     * Note: NO ExamMonthYearId on this endpoint.
     */
    public Map<String, Object> getMidResults(int examTypeId, String pin, int schemeId, int semYearId) {
        JsonNode rootNode = executeJsonGet(
            "mid-results",
            "SBTET mid result service is temporarily unavailable.",
            client -> client.get()
                .uri(uriBuilder -> uriBuilder
                    .path("/Results/GetC18MidStudentWiseReport")
                    .queryParam("ExamTypeId", examTypeId)
                    .queryParam("Pin", pin.trim())
                    .queryParam("SchemeId", schemeId)
                    .queryParam("SemYearId", semYearId)
                    .build())
                .retrieve()
                .body(String.class)
        );
        return processMidResultsJson(rootNode);
    }

    /**
     * Scheme discovery endpoint.
     */
    public JsonNode getSchemeDiscovery() {
        return executeJsonGet(
            "scheme-discovery",
            "SBTET discovery service is temporarily unavailable.",
            client -> client.get()
                .uri("/Results/GetSchemeDataForResults")
                .retrieve()
                .body(String.class)
        );
    }

    /**
     * Exam type discovery endpoint.
     */
    public JsonNode getExamTypeDiscovery() {
        return executeJsonGet(
            "exam-type-discovery",
            "SBTET discovery service is temporarily unavailable.",
            client -> client.get()
                .uri("/Results/GetExamTypeForResults")
                .retrieve()
                .body(String.class)
        );
    }


    public JsonNode getActiveCirculars() {
        JsonNode rootNode = executeJsonGet(
            "circulars",
            "SBTET circulars service is temporarily unavailable.",
            client -> client.get()
                .uri("/AdminService/getCircularsActive")
                .retrieve()
                .body(String.class)
        );
        return rootNode.path("Table");
    }



    private JsonNode parseDoubleEncodedJson(String raw) throws Exception {
        JsonNode firstPass = objectMapper.readTree(raw);
        if (firstPass.isTextual()) {
            return objectMapper.readTree(firstPass.asText());
        }
        return firstPass;
    }

    private Map<String, Object> processAttendanceJson(JsonNode rootNode, String pin) {
        Map<String, Object> result = new HashMap<>();
        result.put("success", true);
        result.put("pin", pin);

        JsonNode tableNode = rootNode.path("Table");
        JsonNode table1Node = rootNode.path("Table1"); // Daily status records
        JsonNode table2Node = rootNode.path("Table2"); // Month lookup

        System.out.println("========== Table1 (daily records) ==========");
        System.out.println(table1Node.toPrettyString());


        if (tableNode.isArray() && !tableNode.isEmpty()) {
            JsonNode summary = tableNode.get(0);
            int workingDays = summary.path("WorkingDays").asInt(0);
            int examsWorkingDays = summary.path("ExamsWorkingDays").asInt(workingDays);

            String attendeeId = summary.path("AttendeeId").asText(null);
            String semester = summary.hasNonNull("Semester") ? summary.path("Semester").asText() : (summary.path("semid").asInt(0) > 0 ? summary.path("semid").asInt() + "SEM" : null);


                        // Confirmed SBTET biometric fields:
            // "Percentage" or "TotalPercentage" represents current academic standing (e.g. 40.0)
            double currentStandingPct = summary.hasNonNull("Percentage")
                    ? summary.path("Percentage").asDouble(0.0)
                    : summary.path("TotalPercentage").asDouble(0.0);

            // "ExamsPer" represents examination eligibility percentage (e.g. 95.56)
            double examEligibilityPct = summary.hasNonNull("ExamsPer")
                    ? summary.path("ExamsPer").asDouble(0.0)
                    : (summary.hasNonNull("TotalPercentage") ? summary.path("TotalPercentage").asDouble(currentStandingPct) : currentStandingPct);

            BigDecimal currentStanding = BigDecimal.valueOf(currentStandingPct).setScale(2, RoundingMode.HALF_UP);
            BigDecimal examEligibility = BigDecimal.valueOf(examEligibilityPct).setScale(2, RoundingMode.HALF_UP);
            boolean detentionRisk = examEligibility.compareTo(new BigDecimal("75.00")) < 0;

            // "NumberOfDaysPresent": 72.0 (regular present days)
            int presentDays = summary.hasNonNull("NumberOfDaysPresent")
                    ? (int) Math.round(summary.path("NumberOfDaysPresent").asDouble())
                    : (int) Math.round(currentStandingPct / 100.0 * workingDays);

            // "ExamsNDP": 172.0 (exams number of days present)
            int examsPresentDays = summary.hasNonNull("ExamsNDP")
                    ? (int) Math.round(summary.path("ExamsNDP").asDouble())
                    : (int) Math.round(examEligibilityPct / 100.0 * examsWorkingDays);

            int absentDays = Math.max(0, workingDays - presentDays);

            result.put("workingDays", workingDays);
            result.put("presentDays", presentDays);
            result.put("examsPresentDays", examsPresentDays);
            result.put("presentDaysIsEstimated", !summary.hasNonNull("NumberOfDaysPresent"));
            result.put("absentDays", absentDays);
            result.put("examsWorkingDays", examsWorkingDays);
            result.put("currentStandingPercentage", currentStanding);
            result.put("examEligibilityPercentage", examEligibility);
            result.put("isDetentionRisk", detentionRisk);
            result.put("attendeeId", attendeeId);
            result.put("semester", semester);

            result.put("summary", summary);
        }

        result.put("dailyRecords", table1Node);
        result.put("monthLookup", table2Node);
        result.put("rawResponse", rootNode.toString());
        return result;
    }
//
//    private Map<String, Object> processSemesterResultsJson(JsonNode rootNode) {
//        Map<String, Object> result = new HashMap<>();
//        result.put("success", true);
//
//        // StudentInfo[0]
//        JsonNode studentInfo = rootNode.path("StudentInfo");
//        if (studentInfo.isArray() && !studentInfo.isEmpty()) {
//            result.put("studentInfo", studentInfo.get(0));
//        }
//
//        // StudentWiseReport[]
//        result.put("studentWiseReport", rootNode.path("StudentWiseReport"));
//
//        // StudentSGPACGPAInfo[0]
//        JsonNode sgpaCgpa = rootNode.path("StudentSGPACGPAInfo");
//        if (sgpaCgpa.isArray() && !sgpaCgpa.isEmpty()) {
//            result.put("studentSGPACGPAInfo", sgpaCgpa.get(0));
//        }
//
//        // StudentSubjectTotal[0]
//        JsonNode subjectTotal = rootNode.path("StudentSubjectTotal");
//        if (subjectTotal.isArray() && !subjectTotal.isEmpty()) {
//            result.put("studentSubjectTotal", subjectTotal.get(0));
//        }
//
//        return result;
//    }
private Map<String, Object> processSemesterResultsJson(JsonNode rootNode) {

    Map<String, Object> result = new HashMap<>();
    result.put("success", true);

    // SBTET returns:
    // [
    //   {
    //      "studentWiseReport": [...],
    //      "studentInfo": [...],
    //      ...
    //   }
    // ]

    JsonNode targetNode;

    // Unwrap outer array
    if (rootNode.isArray() && !rootNode.isEmpty()) {
        targetNode = rootNode.get(0);
    } else {
        targetNode = rootNode;
    }

    // -----------------------------
    // Student Info
    // -----------------------------
    JsonNode studentInfo = targetNode.path("studentInfo");

    if (studentInfo.isArray() && !studentInfo.isEmpty()) {
        result.put("studentInfo", studentInfo.get(0));
    } else {
        result.put("studentInfo", studentInfo);
    }

    // -----------------------------
    // Subject-wise Result
    // -----------------------------
    JsonNode studentWiseReport =
            targetNode.path("studentWiseReport");

    result.put("studentWiseReport", studentWiseReport);

    // -----------------------------
    // SGPA / CGPA
    // -----------------------------
    JsonNode sgpaCgpa =
            targetNode.path("studentSGPACGPAInfo");

    if (sgpaCgpa.isArray() && !sgpaCgpa.isEmpty()) {
        result.put("studentSGPACGPAInfo", sgpaCgpa.get(0));
    } else {
        result.put("studentSGPACGPAInfo", sgpaCgpa);
    }

    // -----------------------------
    // Subject Total
    // -----------------------------
    JsonNode subjectTotal =
            targetNode.path("studentSubjectTotal");

    if (subjectTotal.isArray() && !subjectTotal.isEmpty()) {
        result.put("studentSubjectTotal", subjectTotal.get(0));
    } else {
        result.put("studentSubjectTotal", subjectTotal);
    }

    // -----------------------------
    // Activities
    // -----------------------------
    JsonNode activities =
            targetNode.path("studentActvities");

    result.put("studentActvities", activities);

    // -----------------------------
    // Cumulative Grade
    // -----------------------------
    JsonNode cumulativeGrade =
            targetNode.path("CumulativeGradeInfo");

    result.put("CumulativeGradeInfo", cumulativeGrade);

    // -----------------------------
    // Branch Subject Grade Info
    // -----------------------------
    JsonNode branchSubjectGradeInfo =
            targetNode.path("branchSubjectGradeInfo");

    result.put("branchSubjectGradeInfo", branchSubjectGradeInfo);

    // -----------------------------
    // C18 Supplementary
    // -----------------------------
    result.put(
            "C18suppleGradeInfo",
            targetNode.path("C18suppleGradeInfo")
    );

    // -----------------------------
    // C18 Semester Info
    // -----------------------------
    result.put(
            "C18SemInfo",
            targetNode.path("C18SemInfo")
    );

    return result;
}
//
//    private Map<String, Object> processMidResultsJson(JsonNode rootNode) {
//        Map<String, Object> result = new HashMap<>();
//        result.put("success", true);
//        result.put("studentInfo", rootNode.path("StudentInfo"));
//        result.put("midReport", rootNode.path("StudentWiseReport").isMissingNode() ? rootNode.path("Table") : rootNode.path("StudentWiseReport"));
//        return result;
//    }
private Map<String, Object> processMidResultsJson(JsonNode rootNode) {
    Map<String, Object> result = new HashMap<>();
    result.put("success", true);

    // If SBTET wraps the response in a root JSON array [...], unwrap element 0
    JsonNode targetNode = rootNode.isArray() && !rootNode.isEmpty()
            ? rootNode.get(0)
            : rootNode;

    // Extract studentInfo (array of 1 element in SBTET's response)
    JsonNode studentInfoNode = targetNode.path("studentInfo");
    if (studentInfoNode.isArray() && !studentInfoNode.isEmpty()) {
        result.put("studentInfo", studentInfoNode.get(0));
    } else {
        result.put("studentInfo", studentInfoNode);
    }

    // Extract studentWiseReport (array of marks)
    result.put("studentWiseReport", targetNode.path("studentWiseReport"));

    return result;
}


    /**
     * Fetches Consolidated Results (stateless proxy).
     * Endpoint: /Results/GetConsolidatedResults?Pin={pin}
     */
//    public Map<String, Object> getConsolidatedResults(String pin) {
//        try {
//            String rawResponse = restClient.get()
//                    .uri(uriBuilder -> uriBuilder
//                            .path("/Results/GetConsolidatedResults")
//                            .queryParam("Pin", pin.trim())
//                            .build())
//                    .retrieve()
//                    .body(String.class);
//
//            if (rawResponse == null || rawResponse.isBlank()) {
//                throw new SbtetServiceException("Empty response from SBTET consolidated results service.");
//            }
//
//            JsonNode rootNode = parseDoubleEncodedJson(rawResponse);
//            return processConsolidatedResultsJson(rootNode);
//        } catch (SbtetServiceException ex) {
//            throw ex;
//        } catch (Exception ex) {
//            throw new SbtetServiceException("SBTET consolidated result service is temporarily unavailable.");
//        }
//    }
    public Map<String, Object> getConsolidatedResults(String pin) {
        JsonNode rootNode = executeJsonGet(
            "consolidated-results",
            "SBTET consolidated result service is temporarily unavailable.",
            client -> client.get()
                .uri(uriBuilder -> uriBuilder
                    .path("/Results/GetConsolidatedResults")
                    .queryParam("Pin", pin.trim())
                    .build())
                .retrieve()
                .body(String.class)
        );
        return processConsolidatedResultsJson(rootNode);
    }
    public Map<String, Object> processConsolidatedResultsJson(JsonNode rootNode) {
        Map<String, Object> result = new HashMap<>();

        // 1. Extract Student Info from Table
        JsonNode table = rootNode.path("Table");
        if (table.isArray() && table.size() > 0) {
            JsonNode student = table.get(0);
            Map<String, String> studentInfo = new HashMap<>();
            studentInfo.put("name", student.path("StudentName").asText(""));
            studentInfo.put("pin", student.path("Pin").asText(""));
            studentInfo.put("branch", student.path("BranchCode").asText(""));
            studentInfo.put("scheme", student.path("Scheme").asText(""));
            studentInfo.put("centerCode", student.path("CenterCode").asText(""));
            studentInfo.put("centerName", student.path("CenterName").asText(""));
            result.put("studentInfo", studentInfo);
        }

        // 2. Extract CGPA Info from Table1
        JsonNode table1 = rootNode.path("Table1");
        if (table1.isArray() && table1.size() > 0) {
            JsonNode cgpaNode = table1.get(0);
            Map<String, Object> cgpaInfo = new HashMap<>();
            cgpaInfo.put("cgpa", cgpaNode.path("CGPA").asDouble(0.0));
            cgpaInfo.put("totalCredits", cgpaNode.path("CgpaTotalCredits").asDouble(0.0));
            cgpaInfo.put("creditsGained", cgpaNode.path("CreditsGained").asDouble(0.0));
            cgpaInfo.put("totalGainedPoints", cgpaNode.path("CgpaTotalGained").asDouble(0.0));
            result.put("cgpaInfo", cgpaInfo);
        }

        // 3. Extract Subject Marks List from Table2
        // 3. Extract Subject Marks List from Table2
        JsonNode table2 = rootNode.path("Table2");
        List<Map<String, Object>> subjectList = new ArrayList<>();
        if (table2.isArray()) {
            for (JsonNode subject : table2) {
                Map<String, Object> subMap = new HashMap<>();
                subMap.put("subjectCode", subject.path("Subject_Code").asText(""));
                subMap.put("subjectName", subject.path("SubjectName").asText(""));
                subMap.put("semester", subject.path("Semester").asText(""));
                subMap.put("semId", subject.path("SemId").asInt(0));
                subMap.put("grade", subject.path("HybridGrade").asText(""));
                subMap.put("gradePoint", subject.path("GradePoint").asInt(0));
                subMap.put("subjectTotal", subject.path("SubjectTotal").asInt(0));
                subMap.put("result", subject.path("ExamStatus").asText(""));
                subMap.put("creditsGained", subject.path("CreditsGained").asDouble(0.0));
                subMap.put("examMonthYear", subject.path("ExamMonthYear").asText(""));

                // Previously missing — these were dropped even though SBTET sends them:
                subMap.put("maxCredits", subject.path("MaxCredits").asDouble(0.0));
                subMap.put("mid1Marks", subject.path("Mid1Marks").asText("0"));
                subMap.put("mid2Marks", subject.path("Mid2Marks").asText("0"));
                subMap.put("internalMarks", subject.path("InternalMarks").asText("0"));
                subMap.put("endExamMarks", subject.path("EndExamMarks").asText("0"));
                subMap.put("totalGradePoints", subject.path("TotalGradePoints").asDouble(0.0));
                subMap.put("wholeOrSupply", subject.path("WholeOrSupply").asText("R"));
                subMap.put("subjectOrder", subject.path("SubjectOrder").asInt(0));

                subjectList.add(subMap);
            }
        }
        result.put("reportList", subjectList);
        // 4. Extract Semester Breakdown from Table3
        JsonNode table3 = rootNode.path("Table3");
        List<Map<String, Object>> semList = new ArrayList<>();
        if (table3.isArray()) {
            for (JsonNode sem : table3) {
                Map<String, Object> semMap = new HashMap<>();
                semMap.put("semId", sem.path("SemId").asInt(0));
                semMap.put("semester", sem.path("Semester").asText(""));
                semMap.put("credits", sem.path("Credits").asDouble(0.0));
                semMap.put("totalGradePoints", sem.path("TotalGradePoints").asDouble(0.0));
                semMap.put("sgpa", sem.path("SGPA").isNull() ? "N/A" : sem.path("SGPA").asText());
                semList.add(semMap);
            }
        }
        result.put("semesterBreakdown", semList);

        result.put("success", true);
        return result;
    }

    private String getFirstValidString(JsonNode node, String... keys) {
        if (node == null || node.isMissingNode()) return "-";
        for (String key : keys) {
            if (node.hasNonNull(key) && !node.get(key).asText().isBlank()) {
                return node.get(key).asText();
            }
        }
        return "-";
    }


    /**
     * Fetches Exam Month Year for Hallticket / Fee Payment.
     * @param studentTypeId 1 for Regular, 2 for Backlog
     */
    public JsonNode getExamMonthYear(int studentTypeId) {
        return executeJsonGet(
            "exam-month-year",
            "SBTET exam month/year service is temporarily unavailable.",
            client -> client.get()
                .uri(uriBuilder -> uriBuilder
                    .path("/PreExamination/GetExamMonthYearForHallticketandFeepayment")
                    .queryParam("DataTypeId", 1)
                    .queryParam("StudentTypeId", studentTypeId > 0 ? studentTypeId : 1)
                    .build())
                .retrieve()
                .body(String.class)
        );
    }

    /**
     * Fetches Challan Numbers for given ExamMonthYearID and PIN.
     */
    public JsonNode getChallanNumbers(int examMonthYearId, String pin) {
        return executeJsonGet(
            "challan-numbers",
            "SBTET challan number service is temporarily unavailable.",
            client -> client.get()
                .uri(uriBuilder -> uriBuilder
                    .path("/PreExamination/GetChallanNumbers")
                    .queryParam("ExamMonthYearID", examMonthYearId)
                    .queryParam("PIN", pin.trim())
                    .queryParam("PaymentSubTypeID", 1)
                    .queryParam("PaymentTypeID", 1)
                    .build())
                .retrieve()
                .body(String.class)
        );
    }

    /**
     * Finds full transaction and receipt details by Challan Number.
     */
    public Map<String, Object> findChallanDetails(String chalanaNo) {
        JsonNode rootNode = executeJsonGet(
            "challan-details",
            "SBTET challan detail service is temporarily unavailable.",
            client -> client.get()
                .uri(uriBuilder -> uriBuilder
                    .path("/PreExamination/FindchalanaNo")
                    .queryParam("chalanaNo", chalanaNo.trim())
                    .build())
                .retrieve()
                .body(String.class)
        );
        return processChallanDetailsJson(rootNode);
    }

    private Map<String, Object> processChallanDetailsJson(JsonNode rootNode) {
        Map<String, Object> result = new HashMap<>();
        result.put("success", true);

        JsonNode tableNode = rootNode.path("Table");
        JsonNode table1Node = rootNode.path("Table1");

        if (tableNode.isArray() && !tableNode.isEmpty()) {
            JsonNode txn = tableNode.get(0);
            Map<String, Object> txnDetails = new HashMap<>();

            txnDetails.put("referenceNumber", txn.path("subscriberid").asText(""));
            txnDetails.put("bankTxnNumber", txn.path("bankrefno").asText("") + "-" + txn.path("addtninfo6").asText(""));
            txnDetails.put("paymentStatus", txn.path("errordesc").asText(""));
            txnDetails.put("pin", txn.path("addtninfo3").asText(""));
            txnDetails.put("feeType", txn.path("addtninfo5").asText(""));
            txnDetails.put("feeAmount", txn.path("txnamt").asText("0.00"));
            txnDetails.put("date", txn.path("txndate").asText(""));
            txnDetails.put("txnRefNo", txn.path("txnrefno").asText(""));

            result.put("receiptDetails", txnDetails);
        }

        if (table1Node.isArray() && !table1Node.isEmpty()) {
            result.put("pinDetails", table1Node.get(0));
        }

        return result;
    }

// ============================================================
// ADD THESE THREE METHODS INTO YOUR EXISTING SbtetClient CLASS
// (same class that already has getExamMonthYear, getChallanNumbers, etc.)
// ============================================================
    public JsonNode getAllCourses() {
        return executeJsonGet(
            "all-courses",
            "SBTET course service is temporarily unavailable.",
            client -> client.get()
                .uri("/AdminService/GetAllCourses")
                .retrieve()
                .body(String.class)
        );
    }

    public JsonNode getCollegeWiseCourses(String branchCode) {
        return executeJsonGet(
            "college-wise-courses",
            "SBTET college-wise course service is temporarily unavailable.",
            client -> client.get()
                .uri(uriBuilder -> uriBuilder
                    .path("/AdminService/GetCollegeWiseCourses")
                    .queryParam("BranchCode", branchCode.trim())
                    .build())
                .retrieve()
                .body(String.class)
        );
    }

    public String getCurrentAcademicYear() {
        try {
            return getCurrentAcademicYearLiveOrThrow();
        } catch (Exception ex) {
            // Fallback default if live API fails
            return "2026-27";
        }
    }

    /**
     * Fetches current Academic Year from SBTET without swallowing outages, allowing callers
     * to distinguish live values from offline snapshots.
     */
    public String getCurrentAcademicYearLiveOrThrow() {
        JsonNode rootNode = executeJsonGet(
            "academic-year",
            "SBTET GetCurrentAcademicYear service is temporarily unavailable.",
            client -> client.get()
                .uri("/AdminService/GetCurrentAcademicYear")
                .retrieve()
                .body(String.class)
        );
        JsonNode tableNode = rootNode.path("Table");
        if (tableNode.isArray() && !tableNode.isEmpty()) {
            String year = tableNode.get(0).path("AcademicYear").asText("").trim();
            if (!year.isEmpty()) {
                return year;
            }
        }
        throw new SbtetServiceException("SBTET GetCurrentAcademicYear returned no rows.");
    }

    /**
     * Fetches website visitor counter from SBTET.
     */
    public JsonNode getWebsiteVisitorCount() {
        return executeJsonGet(
            "visitor-count",
            "SBTET visitor count service is temporarily unavailable.",
            client -> client.get()
                .uri("/PreExamination/GetWebSiteVisiterCount")
                .retrieve()
                .body(String.class)
        );
    }

    /**
     * Fetches homepage student services counters from SBTET.
     */
    public JsonNode getStudentServicesCounts() {
        return executeJsonGet(
            "service-counts",
            "SBTET student services count service is temporarily unavailable.",
            client -> client.get()
                .uri("/PreExamination/GetStudentServicesCounts")
                .retrieve()
                .body(String.class)
        );
    }
    // ============================================================
// ADD THIS METHOD INTO YOUR EXISTING SbtetClient CLASS
// ============================================================

    /**
     * Fetches the college summary breakdown by type (Government / Private Aided / Private Unaided).
     * Endpoint: GET /AdminService/GetCollegeSummary
     * Returns: {"Table":[{"TypeName":"Government","CollegeCount":59,"TotalIntake":17130}, ...]}
     */
    public JsonNode getCollegeSummary() {
        JsonNode rootNode = executeJsonGet(
            "college-summary",
            "SBTET GetCollegeSummary service is temporarily unavailable.",
            client -> client.get()
                .uri("/AdminService/GetCollegeSummary")
                .retrieve()
                .body(String.class)
        );
        return rootNode.path("Table");
    }

}
