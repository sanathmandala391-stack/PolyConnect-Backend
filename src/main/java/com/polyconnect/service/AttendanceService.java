package com.polyconnect.service;

import com.polyconnect.entity.Attendance;
import com.polyconnect.entity.AttendanceHistory;
import com.polyconnect.entity.Student;
import com.polyconnect.exception.ResourceNotFoundException;
import com.polyconnect.integration.sbtet.SbtetAttendanceSyncService;
import com.polyconnect.repository.AttendanceHistoryRepository;
import com.polyconnect.repository.AttendanceRepository;
import com.polyconnect.repository.StudentRepository;
import com.polyconnect.security.TenantContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class AttendanceService {

    private final SbtetAttendanceSyncService syncService;
    private final AttendanceRepository attendanceRepository;
    private final AttendanceHistoryRepository attendanceHistoryRepository;
    private final StudentRepository studentRepository;

    public AttendanceService(
            SbtetAttendanceSyncService syncService,
            AttendanceRepository attendanceRepository,
            AttendanceHistoryRepository attendanceHistoryRepository,
            StudentRepository studentRepository
    ) {
        this.syncService = syncService;
        this.attendanceRepository = attendanceRepository;
        this.attendanceHistoryRepository = attendanceHistoryRepository;
        this.studentRepository = studentRepository;
    }

    /**
     * Live attendance sync — keeps HTTP external fetch outside DB transactions inside syncService.
     */
    public Attendance getLiveAttendanceReport(String pin) {
        Student student = studentRepository.findByPin(pin)
                .orElseThrow(() -> new ResourceNotFoundException("Student with PIN " + pin + " not found."));
        return syncService.syncStudentAttendance(student);
    }

    public Attendance getStudentAttendance(String pin) {
        return attendanceRepository.findByStudentPin(pin)
                .orElseGet(() -> {
                    Student student = studentRepository.findByPin(pin)
                            .orElseThrow(() -> new ResourceNotFoundException("Student with PIN " + pin + " not found."));
                    return syncService.syncStudentAttendance(student);
                });
    }

    @Transactional(readOnly = true)
    public List<AttendanceHistory> getAttendanceHistory(String pin) {
        return attendanceHistoryRepository.findByStudentPinOrderBySnapshotDateAsc(pin);
    }

    @Transactional(readOnly = true)
    public List<Attendance> getDepartmentAttendanceForCurrentHod() {
        Long collegeId = TenantContext.getRequiredCollegeId();
        Long branchId = TenantContext.getRequiredBranchId();
        return attendanceRepository.findByCollegeIdAndBranchId(collegeId, branchId);
    }

    @Transactional(readOnly = true)
    public List<Attendance> getDepartmentDetentionRisksForCurrentHod() {
        Long collegeId = TenantContext.getRequiredCollegeId();
        Long branchId = TenantContext.getRequiredBranchId();
        return attendanceRepository.findByCollegeIdAndBranchIdAndDetentionRiskTrue(collegeId, branchId);
    }
}
