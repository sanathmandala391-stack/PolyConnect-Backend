package com.polyconnect.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.polyconnect.entity.*;
import com.polyconnect.integration.sbtet.SbtetClient;
import com.polyconnect.repository.*;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ResultAutomationServiceTest {

    private Map<String, Object> buildSubject(String code, String name, String sem, int semId, String emyr, int total, String grade, String res) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("subjectCode", code);
        m.put("subjectName", name);
        m.put("semester", sem);
        m.put("semId", semId);
        m.put("examMonthYear", emyr);
        m.put("mid1Marks", "18");
        m.put("mid2Marks", "19");
        m.put("internalMarks", "37");
        m.put("endExamMarks", String.valueOf(total - 37));
        m.put("subjectTotal", total);
        m.put("grade", grade);
        m.put("result", res);
        return m;
    }

    @Test
    void detectsNewAndUpdatedResultsWithoutDuplicateEmails() throws Exception {
        SbtetClient sbtetClient = mock(SbtetClient.class);
        StudentRepository studentRepo = mock(StudentRepository.class);
        SbtetSchemeRepository schemeRepo = mock(SbtetSchemeRepository.class);
        SbtetSemesterRepository semRepo = mock(SbtetSemesterRepository.class);
        SbtetExamMonthYearRepository emyrRepo = mock(SbtetExamMonthYearRepository.class);
        ResultNotificationRecordRepository recordRepo = mock(ResultNotificationRecordRepository.class);
        NotificationService notifService = mock(NotificationService.class);
        EmailService emailService = mock(EmailService.class);

        College col = new College("047", "Govt Polytechnic", "Hyd", "Hyderabad");
        Branch br = new Branch("CS", "Computer Engineering", "CSE");
        Student st = new Student();
        st.setId(10L);
        st.setPin("24047-CS-023");
        st.setFullName("Mandala Sanathkumar");
        st.setEmail("student@example.com");
        st.setSchemeCode("C24");
        st.setCurrentSemester("4SEM");
        st.setCollege(col);
        st.setBranch(br);

        Map<String, ResultNotificationRecord> inMemoryDb = new LinkedHashMap<>();

        when(studentRepo.findByStatus(UserStatus.APPROVED)).thenReturn(List.of(st));
        when(schemeRepo.findByActiveTrue()).thenReturn(List.of());
        when(semRepo.findByActiveTrueOrderBySequenceIdAsc()).thenReturn(List.of());
        when(emyrRepo.findByActiveTrueOrderBySbtetIdDesc()).thenReturn(List.of());
        when(sbtetClient.getExamMonthYear(1)).thenReturn(new ObjectMapper().createObjectNode());

        when(recordRepo.findAll()).thenAnswer(inv -> new ArrayList<>(inMemoryDb.values()));
        when(recordRepo.saveAll(anyList())).thenAnswer(inv -> {
            List<ResultNotificationRecord> items = inv.getArgument(0);
            for (ResultNotificationRecord r : items) {
                inMemoryDb.put(r.getStudentPin() + "::" + r.getResultKey(), r);
            }
            return items;
        });

        List<Map<String, Object>> sem1And2 = new ArrayList<>();
        sem1And2.add(buildSubject("CS-101", "Maths I", "1SEM", 1, "DEC-2024", 82, "A", "P"));
        sem1And2.add(buildSubject("CS-201", "Data Structures", "2SEM", 2, "JUN-2025", 91, "A+", "P"));

        Map<String, Object> consol1 = new HashMap<>();
        consol1.put("success", true);
        consol1.put("studentInfo", Map.of("name", "Mandala Sanathkumar", "pin", "24047-CS-023", "branch", "CS", "scheme", "C24", "centerName", "Govt Polytechnic"));
        consol1.put("cgpaInfo", Map.of("cgpa", 9.15, "totalCredits", 40.0, "creditsGained", 40.0));
        consol1.put("semesterBreakdown", List.of(
            Map.of("semester", "1SEM", "sgpa", "8.90"),
            Map.of("semester", "2SEM", "sgpa", "9.40")
        ));
        consol1.put("reportList", sem1And2);

        when(sbtetClient.getConsolidatedResults("24047-CS-023")).thenReturn(consol1);

        ResultAutomationService service = new ResultAutomationService(
            sbtetClient, studentRepo, schemeRepo, semRepo, emyrRepo, recordRepo, notifService, emailService
        );

        // 1st Run: first baseline notifies ONLY newest semester (2SEM), saves both 1SEM + 2SEM
        ResultAutomationService.ResultAutomationSummary run1 = service.detectAndPrepareResultEmails(true, false);
        assertEquals(1, run1.newResultsDetected());
        assertEquals(1, run1.emails().size());
        assertEquals("2SEM", run1.emails().get(0).semester());
        assertTrue(run1.emails().get(0).htmlBody().contains("Data Structures"));
        assertTrue(run1.emails().get(0).htmlBody().contains("STATE BOARD OF TECHNICAL EDUCATION"));
        assertEquals(2, inMemoryDb.size());
        assertEquals(BigDecimal.valueOf(9.15), st.getCgpa());

        // 2nd Run: unchanged -> 0 emails sent
        ResultAutomationService.ResultAutomationSummary run2 = service.detectAndPrepareResultEmails(true, false);
        assertEquals(0, run2.newResultsDetected());
        assertTrue(run2.emails().isEmpty());

        // 3rd Run: SBTET publishes 3SEM -> immediately detected!
        List<Map<String, Object>> sem1To3 = new ArrayList<>(sem1And2);
        sem1To3.add(buildSubject("CS-301", "Operating Systems", "3SEM", 3, "DEC-2025", 88, "A+", "P"));
        consol1.put("reportList", sem1To3);
        consol1.put("semesterBreakdown", List.of(
            Map.of("semester", "1SEM", "sgpa", "8.90"),
            Map.of("semester", "2SEM", "sgpa", "9.40"),
            Map.of("semester", "3SEM", "sgpa", "9.25")
        ));

        ResultAutomationService.ResultAutomationSummary run3 = service.detectAndPrepareResultEmails(true, false);
        assertEquals(1, run3.newResultsDetected());
        assertEquals(1, run3.emails().size());
        assertEquals("3SEM", run3.emails().get(0).semester());
        assertTrue(run3.emails().get(0).htmlBody().contains("Operating Systems"));
    }
}
