package com.polyconnect.ai.tools;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.polyconnect.ai.security.StudentContext;
import com.polyconnect.entity.Student;
import com.polyconnect.repository.StudentRepository;
import com.polyconnect.service.SbtetResultService;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.*;

@Component
public class ResultTools {

    private final SbtetResultService resultService;
    private final StudentRepository studentRepository;

    // Strictly PIN-scoped short cache (90s) so follow-up questions in the same chat don't re-poll SBTET.
    private final Cache<String, Map<String, Object>> perPinResultsCache = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofSeconds(90))
            .maximumSize(300)
            .build();

    public ResultTools(SbtetResultService resultService, StudentRepository studentRepository) {
        this.resultService = resultService;
        this.studentRepository = studentRepository;
    }

    private Map<String, Object> fetchCompactResultsForPin(String pin, String filterSemester) {
        Map<String, Object> raw = perPinResultsCache.get(pin, resultService::fetchConsolidatedResults);
        if (raw == null) return Map.of();

        Map<String, Object> compact = new LinkedHashMap<>();
        if (raw.containsKey("studentInfo")) compact.put("studentInfo", raw.get("studentInfo"));
        if (raw.containsKey("cgpaInfo")) compact.put("cgpaInfo", raw.get("cgpaInfo"));
        if (raw.containsKey("semesterBreakdown")) compact.put("semesterBreakdown", raw.get("semesterBreakdown"));

        Object reportObj = raw.get("reportList");
        if (reportObj instanceof List<?> allSubjects && !allSubjects.isEmpty()) {
            List<Map<String, Object>> failedSubjects = new ArrayList<>();
            List<Map<String, Object>> targetSubjects = new ArrayList<>();

            int maxSemId = 0;
            for (Object item : allSubjects) {
                if (item instanceof Map<?, ?> sub) {
                    Object sidObj = sub.get("semId");
                    if (sidObj instanceof Number n && n.intValue() > maxSemId) {
                        maxSemId = n.intValue();
                    }
                }
            }

            String targetNorm = filterSemester != null ? filterSemester.trim().toUpperCase() : "";

            for (Object item : allSubjects) {
                if (!(item instanceof Map<?, ?> sub)) continue;
                String resStatus = String.valueOf(sub.get("result"));
                String semStr = String.valueOf(sub.get("semester"));
                int semId = sub.get("semId") instanceof Number n ? n.intValue() : 0;

                Map<String, Object> slim = new LinkedHashMap<>();
                slim.put("subjectCode", sub.get("subjectCode"));
                slim.put("subjectName", sub.get("subjectName"));
                slim.put("semester", semStr);
                slim.put("total", sub.get("subjectTotal"));
                slim.put("grade", sub.get("grade"));
                slim.put("result", resStatus);

                if (!"P".equalsIgnoreCase(resStatus) && !"PASS".equalsIgnoreCase(resStatus)) {
                    failedSubjects.add(slim);
                }

                boolean matchesSem = !targetNorm.isBlank()
                        ? (semStr.toUpperCase().contains(targetNorm) || targetNorm.contains(String.valueOf(semId)))
                        : (semId == maxSemId);

                if (matchesSem) {
                    targetSubjects.add(slim);
                }
            }

            compact.put("activeBacklogsCount", failedSubjects.size());
            compact.put("failedSubjects", failedSubjects);
            compact.put("focusedSemesterSubjects", targetSubjects);
            compact.put("totalSubjectsRecorded", allSubjects.size());
        }

        return compact;
    }

    /**
     * Retrieves compact consolidated diploma results (reduces LLM prompt size by ~15x).
     */
    public Map<String, Object> getMyConsolidatedResults() {
        Student student = StudentContext.getAuthenticatedStudent(studentRepository);
        Map<String, Object> compact = fetchCompactResultsForPin(student.getPin(), null);

        Map<String, Object> res = new HashMap<>();
        res.put("studentPin", student.getPin());
        res.put("studentName", student.getFullName());
        res.put("scheme", student.getSchemeCode());
        res.put("cgpa", student.getCgpa() != null ? student.getCgpa().doubleValue() : 0.0);
        res.put("totalBacklogs", student.getTotalBacklogs() != null ? student.getTotalBacklogs() : 0);
        res.put("resultsData", compact);

        return res;
    }

    /**
     * Retrieves the student's results for a specific semester or latest semester.
     */
    public Map<String, Object> getMySemesterResults(String semester) {
        Student student = StudentContext.getAuthenticatedStudent(studentRepository);
        String targetSem = (semester != null && !semester.isBlank()) ? semester : student.getCurrentSemester();
        Map<String, Object> compact = fetchCompactResultsForPin(student.getPin(), targetSem);

        Map<String, Object> res = new HashMap<>();
        res.put("studentPin", student.getPin());
        res.put("requestedSemester", targetSem);
        res.put("resultsData", compact);

        return res;
    }
}
