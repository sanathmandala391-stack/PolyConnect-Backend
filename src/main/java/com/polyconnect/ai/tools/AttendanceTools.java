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

        int p = att.getPresentDays() != null ? att.getPresentDays() : 0;
        int w = att.getWorkingDays() != null ? att.getWorkingDays() : 0;
        int absent = att.getAbsentDays() != null ? att.getAbsentDays() : Math.max(0, w - p);
        int examsTotal = (att.getExamsWorkingDays() != null && att.getExamsWorkingDays() > 0) ? att.getExamsWorkingDays() : 90;
        double dailyGain = BigDecimal.valueOf(100.0 / examsTotal).setScale(3, RoundingMode.HALF_UP).doubleValue();

        double currentPer = att.getCurrentStandingPercentage() != null ? att.getCurrentStandingPercentage().doubleValue() : 0.0;
        double examEligibilityPer = att.getExamEligibilityPercentage() != null
                ? att.getExamEligibilityPercentage().doubleValue()
                : BigDecimal.valueOf((p * 100.0) / examsTotal).setScale(2, RoundingMode.HALF_UP).doubleValue();

        res.put("currentStandingPercentage", currentPer);
        res.put("examEligibilityPercentage", examEligibilityPer);
        res.put("currentPresentDays", p);
        res.put("currentWorkingDays", w);
        res.put("currentAbsentDays", absent);
        res.put("examsTotalWorkingDays", examsTotal);
        res.put("dailyPercentagePerDay", dailyGain);

        double T = targetPercentage;
        int requiredPresentSem = (int) Math.ceil((T / 100.0) * examsTotal);
        int additionalDaysSem = Math.max(0, requiredPresentSem - p);
        int maxLeavesInSemester = (int) Math.floor(((100.0 - T) / 100.0) * examsTotal);
        int leavesRemainingSem = Math.max(0, maxLeavesInSemester - absent);
        int remainingWorkingDays = Math.max(0, examsTotal - w);
        leavesRemainingSem = Math.min(leavesRemainingSem, remainingWorkingDays);

        res.put("requiredPresentDaysForTarget", requiredPresentSem);
        res.put("additionalDaysNeededForSemesterTarget", additionalDaysSem);
        res.put("maxLeavesAllowedInSemester", maxLeavesInSemester);
        res.put("leavesRemainingWithoutDetention", leavesRemainingSem);
        res.put("remainingWorkingDaysInSemester", remainingWorkingDays);

        res.put("statusSummary", String.format(
            "Your exam attendance is %.2f%% (%d out of %d semester days). Right now, your attendance so far is %.2f%% (%d out of %d classes held).",
            examEligibilityPer, p, examsTotal, currentPer, p, w
        ));
        res.put("targetAdvice", additionalDaysSem == 0
            ? String.format("Great! You already reached %d%% (%d present days out of %d, +%.3f%% per day).", targetPercentage, requiredPresentSem, examsTotal, dailyGain)
            : String.format("You need to attend %d more days (%d total out of %d) to reach %d%%. Each day adds +%.3f%%.", additionalDaysSem, requiredPresentSem, examsTotal, targetPercentage, dailyGain)
        );
        res.put("leaveAdvice", leavesRemainingSem == 0
            ? String.format("You cannot take any more leave if you want %d%%. You already missed %d days out of %d allowed leaves in this %d-day semester.", targetPercentage, absent, maxLeavesInSemester, examsTotal)
            : String.format("Out of %d allowed leaves in a %d-day semester, you missed %d days. You can still take up to %d days of leave safely.", maxLeavesInSemester, examsTotal, absent, leavesRemainingSem)
        );
        res.put("whyStandingAdvice", String.format(
            "Your attendance so far is %.2f%% because you went to %d out of %d classes held (%d missed). Out of all %d semester days, it is %.2f%%.",
            currentPer, p, w, absent, examsTotal, examEligibilityPer
        ));

        if (currentPer >= T) {
            // How many classes can be missed: (100*P - T*W) / T
            int canMiss = (int) Math.floor((100.0 * p - T * w) / T);
            res.put("status", "ABOVE_TARGET");
            res.put("canMissClassesWithoutDetention", Math.max(0, canMiss));
            res.put("advice", res.get("statusSummary"));
        } else {
            // How many consecutive classes needed: ceil((T*W - 100*P) / (100 - T))
            if (T >= 100.0) {
                res.put("status", "UNREACHABLE");
                res.put("classesNeeded", "100% is mathematically unreachable once a class has been missed.");
            } else {
                int needed = (int) Math.ceil((T * w - 100.0 * p) / (100.0 - T));
                res.put("status", "BELOW_TARGET");
                res.put("classesNeededToReachTarget", Math.max(0, needed));
                res.put("advice", res.get("targetAdvice"));
            }
        }

        return res;
    }
}
