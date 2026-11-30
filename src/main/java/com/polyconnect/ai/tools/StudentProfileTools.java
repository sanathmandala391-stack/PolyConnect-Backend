package com.polyconnect.ai.tools;

import com.polyconnect.ai.security.StudentContext;
import com.polyconnect.entity.Student;
import com.polyconnect.repository.StudentRepository;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

@Component
public class StudentProfileTools {

    private final StudentRepository studentRepository;

    public StudentProfileTools(StudentRepository studentRepository) {
        this.studentRepository = studentRepository;
    }

    /**
     * Retrieves the authenticated student's full verified official profile and academic status.
     */
    public Map<String, Object> getMyProfile() {
        Student s = StudentContext.getAuthenticatedStudent(studentRepository);

        Map<String, Object> res = new HashMap<>();
        res.put("studentId", s.getId());
        res.put("pin", s.getPin());
        res.put("fullName", s.getFullName());
        res.put("email", s.getEmail());
        res.put("phoneNumber", s.getPhoneNumber() != null ? s.getPhoneNumber() : "Not Provided");
        res.put("collegeName", s.getCollege() != null ? s.getCollege().getName() : "SBTET Polytechnic");
        res.put("collegeCode", s.getCollege() != null ? s.getCollege().getCode() : "047");
        res.put("branchName", s.getBranch() != null ? s.getBranch().getName() : "Diploma");
        res.put("branchCode", s.getBranch() != null ? s.getBranch().getCode() : "CS");
        res.put("schemeCode", s.getSchemeCode());
        res.put("currentSemester", s.getCurrentSemester());
        res.put("admissionYear", s.getAdmissionYear());
        res.put("cgpa", s.getCgpa() != null ? s.getCgpa().doubleValue() : 0.0);
        res.put("totalBacklogs", s.getTotalBacklogs() != null ? s.getTotalBacklogs() : 0);
        res.put("examEligibilityPercentage", s.getExamEligibilityPercentage() != null ? s.getExamEligibilityPercentage().doubleValue() : 0.0);
        res.put("currentStandingPercentage", s.getCurrentStandingPercentage() != null ? s.getCurrentStandingPercentage().doubleValue() : 0.0);
        res.put("isDetentionRisk", s.getDetentionRisk() != null ? s.getDetentionRisk() : false);

        return res;
    }
}
