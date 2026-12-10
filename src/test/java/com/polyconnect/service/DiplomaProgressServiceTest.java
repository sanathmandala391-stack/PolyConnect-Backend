package com.polyconnect.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.polyconnect.entity.*;
import com.polyconnect.repository.AttendanceRepository;
import com.polyconnect.repository.DiplomaSubjectProgressRepository;
import com.polyconnect.repository.StudentRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class DiplomaProgressServiceTest {

    @Mock
    private DiplomaSubjectProgressRepository progressRepository;
    @Mock
    private SbtetResultService sbtetResultService;
    @Mock
    private StudentRepository studentRepository;
    @Mock
    private AttendanceRepository attendanceRepository;

    private static Map<String, Object> subjRow(
            int semId, String sem, String code, String name, String res,
            String rs, String examMY, String total, double crGained, double maxCr, int gp
    ) {
        return Map.ofEntries(
                Map.entry("semId", semId),
                Map.entry("semester", sem),
                Map.entry("subjectCode", code),
                Map.entry("subjectName", name),
                Map.entry("result", res),
                Map.entry("wholeOrSupply", rs),
                Map.entry("examMonthYear", examMY),
                Map.entry("subjectTotal", total),
                Map.entry("creditsGained", crGained),
                Map.entry("maxCredits", maxCr),
                Map.entry("gradePoint", gp)
        );
    }

    @Test
    void deduplicatesClearedBacklogsPreservesAttemptsAndIgnoresUnattemptedSubjects() {
        ObjectMapper mapper = new ObjectMapper();
        DiplomaProgressService service = new DiplomaProgressService(
                progressRepository, sbtetResultService, studentRepository, attendanceRepository, mapper
        );

        Branch branch = new Branch();
        branch.setId(1L);
        branch.setCode("CS");
        branch.setName("Computer Engineering");

        Student student = new Student();
        student.setId(50L);
        student.setPin("24047-CS-023");
        student.setFullName("Test Student");
        student.setSchemeCode("C24");
        student.setCurrentSemester("5SEM");
        student.setBranch(branch);
        student.setTotalBacklogs(1);

        Map<String, DiplomaSubjectProgress> db = new LinkedHashMap<>();
        when(progressRepository.findByStudentIdAndSemIdAndSubjectCode(eq(50L), anyInt(), anyString()))
                .thenAnswer(inv -> Optional.ofNullable(db.get(inv.getArgument(1) + "|" + inv.getArgument(2))));
        when(progressRepository.save(any(DiplomaSubjectProgress.class)))
                .thenAnswer(inv -> {
                    DiplomaSubjectProgress row = inv.getArgument(0);
                    db.put(row.getSemId() + "|" + row.getSubjectCode(), row);
                    return row;
                });
        when(progressRepository.findByStudentIdOrderBySemIdAscSubjectOrderAscSubjectCodeAsc(50L))
                .thenAnswer(inv -> new ArrayList<>(db.values()));

        Attendance att = new Attendance();
        att.setStudentPin("24047-CS-023");
        att.setExamEligibilityPercentage(BigDecimal.valueOf(82.5));
        when(attendanceRepository.findByStudentPin("24047-CS-023")).thenReturn(Optional.of(att));

        List<Map<String, Object>> reportList = List.of(
                subjRow(3, "3SEM", "CS-301", "DBMS", "F", "R", "Nov 2025", "28", 0.0, 4.0, 0),
                subjRow(3, "3SEM", "CS-301", "DBMS", "P", "S", "Apr 2026", "68", 4.0, 4.0, 8),
                subjRow(3, "3SEM", "CS-302", "Operating Systems", "F", "R", "Nov 2025", "22", 0.0, 4.0, 0),
                subjRow(4, "4SEM", "CS-401", "Web Tech", "-", "R", "-", "0", 0.0, 4.0, 0)
        );

        Map<String, Object> consolidated = Map.of(
                "success", true,
                "studentInfo", Map.of("scheme", "C24"),
                "cgpaInfo", Map.of("cgpa", 7.8, "creditsGained", 4.0, "totalCredits", 12.0),
                "reportList", reportList,
                "semesterBreakdown", List.of()
        );

        when(sbtetResultService.fetchConsolidatedResults("24047-CS-023")).thenReturn(consolidated);

        Map<String, Object> response = service.getOrSyncDiplomaProgress(student, true);

        assertEquals(3, response.get("totalSubjects"));
        assertEquals(1, response.get("passedSubjects"));
        assertEquals(1, response.get("pendingBacklogs"));
        assertEquals(1, response.get("notAttemptedSubjects"));
        assertEquals(1, student.getTotalBacklogs());

        @SuppressWarnings("unchecked")
        Map<String, Object> backlogCentre = (Map<String, Object>) response.get("backlogCentre");
        assertEquals(1, backlogCentre.get("activeCount"));
        assertEquals(1, backlogCentre.get("clearedCount"));
        assertEquals(4, backlogCentre.get("totalAttemptsLogged"));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> cleared = (List<Map<String, Object>>) backlogCentre.get("clearedBacklogs");
        assertEquals("CS-301", cleared.get(0).get("subjectCode"));
        assertEquals(2, cleared.get(0).get("attemptCount"));
        assertEquals("Apr 2026", cleared.get(0).get("clearedExamMonthYear"));
    }
}
