package com.polyconnect.ai.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.polyconnect.ai.security.StudentContext;
import com.polyconnect.entity.Student;
import com.polyconnect.repository.StudentRepository;
import com.polyconnect.service.HallticketService;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

@Component
public class HallTicketTools {

    private final HallticketService hallticketService;
    private final StudentRepository studentRepository;

    public HallTicketTools(HallticketService hallticketService, StudentRepository studentRepository) {
        this.hallticketService = hallticketService;
        this.studentRepository = studentRepository;
    }

    /**
     * Checks examination schedule and hall ticket availability for the authenticated student.
     */
    public Map<String, Object> getMyHallTicket() {
        Student student = StudentContext.getAuthenticatedStudent(studentRepository);

        Map<String, Object> res = new HashMap<>();
        res.put("studentPin", student.getPin());
        res.put("studentName", student.getFullName());
        res.put("scheme", student.getSchemeCode());
        res.put("semester", student.getCurrentSemester());

        JsonNode regularMonths = safeGetExamMonths(HallticketService.STUDENT_TYPE_REGULAR);
        JsonNode supplementaryMonths = safeGetExamMonths(HallticketService.STUDENT_TYPE_SUPPLEMENTARY);

        if (regularMonths != null || supplementaryMonths != null) {
            if (regularMonths != null) {
                res.put("activeExamSessions", regularMonths);
            }
            if (supplementaryMonths != null) {
                res.put("supplementaryExamSessions", supplementaryMonths);
            }
            res.put("status", "AVAILABLE");
            res.put("instructions", "Regular and Supplementary/Backlog hall tickets can be downloaded directly from the Hall Tickets section using your PIN.");
        } else {
            res.put("status", "CHECK_PORTAL");
            res.put("message", "SBTET examination schedule is currently updating. Please check the Hall Ticket page.");
        }

        return res;
    }

    private JsonNode safeGetExamMonths(int studentTypeId) {
        try {
            return hallticketService.getExamMonths(studentTypeId);
        } catch (Exception ex) {
            return null;
        }
    }
}
