package com.polyconnect.ai.tools;

import com.polyconnect.ai.security.StudentContext;
import com.polyconnect.entity.Attendance;
import com.polyconnect.entity.AttendanceHistory;
import com.polyconnect.entity.Student;
import com.polyconnect.repository.StudentRepository;
import com.polyconnect.service.AttendanceService;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Component
public class AttendanceTools {

    private final AttendanceService attendanceService;
    private final StudentRepository studentRepository;

    public AttendanceTools(AttendanceService attendanceService, StudentRepository studentRepository) {
        this.attendanceService = attendanceService;
        this.studentRepository = studentRepository;
    }

    /**
     * Retrieves the authenticated student's official attendance records from TiDB.
     */
    public Map<String, Object> getMyAttendance() {
        Student student = StudentContext.getAuthenticatedStudent(studentRepository);
        Attendance att = attendanceService.getStudentAttendance(student.getPin());

        Map<String, Object> res = new HashMap<>();
        res.put("studentPin", student.getPin());
        res.put("studentName", student.getFullName());
        res.put("scheme", student.getSchemeCode());
        res.put("semester", student.getCurrentSemester());

        if (att == null) {
            res.put("status", "NO_RECORDS");
            res.put("message", "No attendance records have been synchronized yet for this semester.");
            return res;
        }

        int workingDays = att.getWorkingDays() != null ? att.getWorkingDays() : 0;
        int presentDays = att.getPresentDays() != null ? att.getPresentDays() : 0;
        int absentDays = att.getAbsentDays() != null ? att.getAbsentDays() : 0;
        int examsWorkingDays = att.getExamsWorkingDays() != null ? att.getExamsWorkingDays() : 90;

        res.put("workingDaysConducted", workingDays);
        res.put("presentDays", presentDays);
        res.put("absentDays", absentDays);
        res.put("examsTotalWorkingDays", examsWorkingDays);
        res.put("currentStandingPercentage", att.getCurrentStandingPercentage() != null ? att.getCurrentStandingPercentage().doubleValue() : 0.0);
        res.put("examEligibilityPercentage", att.getExamEligibilityPercentage() != null ? att.getExamEligibilityPercentage().doubleValue() : 0.0);
        res.put("consecutiveAbsentDays", att.getConsecutiveAbsentDays() != null ? att.getConsecutiveAbsentDays() : 0);
        res.put("isDetentionRisk", att.getDetentionRisk() != null ? att.getDetentionRisk() : false);
        res.put("lastSyncedAt", att.getLastSyncedAt() != null ? att.getLastSyncedAt().format(DateTimeFormatter.ofPattern("dd-MMM-yyyy HH:mm")) : "Recent");

        return res;
    }

    /**
     * Retrieves attendance progression history snapshots for the student.
     */
    public Map<String, Object> getAttendanceHistory() {
        Student student = StudentContext.getAuthenticatedStudent(studentRepository);
        List<AttendanceHistory> history = attendanceService.getAttendanceHistory(student.getPin());

        Map<String, Object> res = new HashMap<>();
        res.put("studentPin", student.getPin());
        res.put("snapshotsCount", history.size());
        res.put("snapshots", history.stream().map(h -> Map.of(
            "date", h.getSnapshotDate().toString(),
            "presentDays", h.getPresentDays(),
            "workingDays", h.getWorkingDays(),
            "currentStandingPercentage", h.getCurrentStandingPercentage().doubleValue(),
            "examEligibilityPercentage", h.getExamEligibilityPercentage().doubleValue()
        )).toList());

        return res;
    }

    /**
     * Mathematically calculates how many future classes must be attended to reach target percentage,
     * or how many classes can be safely missed if currently above target.
     */
    public Map<String, Object> calculateAttendanceTarget(Integer targetPercentage) {
        if (targetPercentage == null || targetPercentage <= 0) {
            targetPercentage = 75; // Default SBTET mandatory threshold
        }

        Student student = StudentContext.getAuthenticatedStudent(studentRepository);
        Attendance att = attendanceService.getStudentAttendance(student.getPin());

        Map<String, Object> res = new HashMap<>();
        res.put("targetPercentage", targetPercentage);

        if (att == null || att.getWorkingDays() == null || att.getWorkingDays() == 0) {
            res.put("error", "Cannot calculate target: No classes have been recorded yet.");
            return res;
        }

        int p = att.getPresentDays();
        int w = att.getWorkingDays();
        double currentPer = att.getCurrentStandingPercentage().doubleValue();
        res.put("currentStandingPercentage", currentPer);
        res.put("currentPresentDays", p);
        res.put("currentWorkingDays", w);

        double T = targetPercentage;

        if (currentPer >= T) {
            // How many classes can be missed: (100*P - T*W) / T
            int canMiss = (int) Math.floor((100.0 * p - T * w) / T);
            res.put("status", "ABOVE_TARGET");
            res.put("canMissClassesWithoutDetention", Math.max(0, canMiss));
            res.put("advice", "You are currently above " + targetPercentage + "%. You can miss up to " + canMiss + " classes without falling below " + targetPercentage + "%.");
        } else {
            // How many consecutive classes needed: ceil((T*W - 100*P) / (100 - T))
            if (T >= 100.0) {
                res.put("status", "UNREACHABLE");
                res.put("classesNeeded", "100% is mathematically unreachable once a class has been missed.");
            } else {
                int needed = (int) Math.ceil((T * w - 100.0 * p) / (100.0 - T));
                res.put("status", "BELOW_TARGET");
                res.put("classesNeededToReachTarget", Math.max(0, needed));
                res.put("advice", "To reach " + targetPercentage + "%, you must attend the next " + needed + " consecutive classes without absence.");
            }
        }

        return res;
    }
}
