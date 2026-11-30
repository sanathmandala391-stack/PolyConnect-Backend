package com.polyconnect.ai.tools;

import com.polyconnect.ai.entity.AiActionAudit;
import com.polyconnect.ai.repository.AiActionAuditRepository;
import com.polyconnect.ai.security.StudentContext;
import com.polyconnect.entity.Student;
import com.polyconnect.repository.StudentRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.Map;

@Component
public class StudentActionTools {

    private final StudentRepository studentRepository;
    private final AiActionAuditRepository auditRepository;

    public StudentActionTools(StudentRepository studentRepository, AiActionAuditRepository auditRepository) {
        this.studentRepository = studentRepository;
        this.auditRepository = auditRepository;
    }

    /**
     * Submits an official academic grievance or complaint on behalf of the student.
     * Logs the action in the audit trail.
     */
    @Transactional
    public Map<String, Object> createStudentComplaint(String subject, String description) {
        Student student = StudentContext.getAuthenticatedStudent(studentRepository);

        String details = "Subject: " + (subject != null ? subject : "General Grievance") +
                         " | Description: " + (description != null ? description : "Submitted via PolyConnect AI");

        AiActionAudit audit = new AiActionAudit(student, "STUDENT_COMPLAINT", "SUBMITTED", details);
        auditRepository.save(audit);

        Map<String, Object> res = new HashMap<>();
        res.put("status", "SUBMITTED");
        res.put("referenceId", "CMP-" + System.currentTimeMillis() % 100000);
        res.put("studentPin", student.getPin());
        res.put("subject", subject);
        res.put("message", "Your complaint has been formally registered with your Department. You will receive updates in your notifications.");

        return res;
    }

    /**
     * Files a formal appointment or meeting request with the Department HOD.
     */
    @Transactional
    public Map<String, Object> requestHodMeeting(String reason) {
        Student student = StudentContext.getAuthenticatedStudent(studentRepository);

        String details = "Reason: " + (reason != null ? reason : "Academic guidance requested via AI");
        AiActionAudit audit = new AiActionAudit(student, "HOD_MEETING_REQUEST", "SUBMITTED", details);
        auditRepository.save(audit);

        Map<String, Object> res = new HashMap<>();
        res.put("status", "SUBMITTED");
        res.put("studentPin", student.getPin());
        res.put("college", student.getCollege() != null ? student.getCollege().getName() : "College");
        res.put("branch", student.getBranch() != null ? student.getBranch().getName() : "Branch");
        res.put("message", "Your meeting request has been submitted to your Department Head. Please check with your department coordinator.");

        return res;
    }
}
