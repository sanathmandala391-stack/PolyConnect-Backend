package com.polyconnect.ai.tools;

import com.polyconnect.ai.security.StudentContext;
import com.polyconnect.entity.Student;
import com.polyconnect.repository.StudentRepository;
import com.polyconnect.service.SbtetResultService;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

@Component
public class ResultTools {

    private final SbtetResultService resultService;
    private final StudentRepository studentRepository;

    public ResultTools(SbtetResultService resultService, StudentRepository studentRepository) {
        this.resultService = resultService;
        this.studentRepository = studentRepository;
    }

    /**
     * Retrieves the student's full consolidated diploma results across all semesters.
     */
    public Map<String, Object> getMyConsolidatedResults() {
        Student student = StudentContext.getAuthenticatedStudent(studentRepository);
        Map<String, Object> raw = resultService.fetchConsolidatedResults(student.getPin());

        Map<String, Object> res = new HashMap<>();
        res.put("studentPin", student.getPin());
        res.put("studentName", student.getFullName());
        res.put("scheme", student.getSchemeCode());
        res.put("cgpa", student.getCgpa() != null ? student.getCgpa().doubleValue() : 0.0);
        res.put("totalBacklogs", student.getTotalBacklogs() != null ? student.getTotalBacklogs() : 0);
        res.put("resultsData", raw);

        return res;
    }

    /**
     * Retrieves the student's results for a specific semester or latest semester.
     */
    public Map<String, Object> getMySemesterResults(String semester) {
        Student student = StudentContext.getAuthenticatedStudent(studentRepository);
        String targetSem = (semester != null && !semester.isBlank()) ? semester : student.getCurrentSemester();

        Map<String, Object> raw = resultService.fetchConsolidatedResults(student.getPin());

        Map<String, Object> res = new HashMap<>();
        res.put("studentPin", student.getPin());
        res.put("requestedSemester", targetSem);
        res.put("resultsData", raw);

        return res;
    }
}
