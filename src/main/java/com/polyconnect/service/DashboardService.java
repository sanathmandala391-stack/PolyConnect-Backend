package com.polyconnect.service;

import com.polyconnect.entity.*;
import com.polyconnect.repository.*;
import com.polyconnect.security.TenantContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class DashboardService {

    private final StudentRepository studentRepository;
    private final AttendanceRepository attendanceRepository;
    private final NotificationRepository notificationRepository;
    private final AnnouncementRepository announcementRepository;
    private final ReputationRepository reputationRepository;
    private final StudentBadgeRepository studentBadgeRepository;
    private final StudentApprovalRepository studentApprovalRepository;
    private final HodApprovalRepository hodApprovalRepository;
    private final CertificateApplicationRepository certificateApplicationRepository;
    private final StudentComplaintRepository studentComplaintRepository;

    public DashboardService(
        StudentRepository studentRepository,
        AttendanceRepository attendanceRepository,
        NotificationRepository notificationRepository,
        AnnouncementRepository announcementRepository,
        ReputationRepository reputationRepository,
        StudentBadgeRepository studentBadgeRepository,
        StudentApprovalRepository studentApprovalRepository,
        HodApprovalRepository hodApprovalRepository
    ) {
        this(
            studentRepository,
            attendanceRepository,
            notificationRepository,
            announcementRepository,
            reputationRepository,
            studentBadgeRepository,
            studentApprovalRepository,
            hodApprovalRepository,
            null,
            null
        );
    }

    public DashboardService(
        StudentRepository studentRepository,
        AttendanceRepository attendanceRepository,
        NotificationRepository notificationRepository,
        AnnouncementRepository announcementRepository,
        ReputationRepository reputationRepository,
        StudentBadgeRepository studentBadgeRepository,
        StudentApprovalRepository studentApprovalRepository,
        HodApprovalRepository hodApprovalRepository,
        CertificateApplicationRepository certificateApplicationRepository
    ) {
        this(
            studentRepository,
            attendanceRepository,
            notificationRepository,
            announcementRepository,
            reputationRepository,
            studentBadgeRepository,
            studentApprovalRepository,
            hodApprovalRepository,
            certificateApplicationRepository,
            null
        );
    }

    @Autowired
    public DashboardService(
        StudentRepository studentRepository,
        AttendanceRepository attendanceRepository,
        NotificationRepository notificationRepository,
        AnnouncementRepository announcementRepository,
        ReputationRepository reputationRepository,
        StudentBadgeRepository studentBadgeRepository,
        StudentApprovalRepository studentApprovalRepository,
        HodApprovalRepository hodApprovalRepository,
        CertificateApplicationRepository certificateApplicationRepository,
        StudentComplaintRepository studentComplaintRepository
    ) {
        this.studentRepository = studentRepository;
        this.attendanceRepository = attendanceRepository;
        this.notificationRepository = notificationRepository;
        this.announcementRepository = announcementRepository;
        this.reputationRepository = reputationRepository;
        this.studentBadgeRepository = studentBadgeRepository;
        this.studentApprovalRepository = studentApprovalRepository;
        this.hodApprovalRepository = hodApprovalRepository;
        this.certificateApplicationRepository = certificateApplicationRepository;
        this.studentComplaintRepository = studentComplaintRepository;
    }

    /**
     * Complete Student Overview Dashboard: Profile, Dual Attendance %, SGPA/CGPA, Unread Notifications, Badges.
     */
    @Transactional(readOnly = true)
    public Map<String, Object> getStudentDashboard(Student student) {
        Map<String, Object> data = new HashMap<>();
        data.put("student", student);

        attendanceRepository.findByStudentPin(student.getPin()).ifPresent(att ->
            data.put("attendance", att)
        );

        data.put("unreadNotificationsCount", notificationRepository.countByUserIdAndReadFalse(student.getId()));
        data.put("badges", studentBadgeRepository.findByStudentId(student.getId()));
        reputationRepository.findById(student.getId()).ifPresent(rep -> data.put("reputation", rep));

        // Bounded announcements (top 10 statewide + top 10 college-wide excluding other branches' notices)
        List<Announcement> announcements = new ArrayList<>(
            announcementRepository.findTop10ByTargetScopeOrderByPublishedAtDesc("STATEWIDE")
        );
        if (student.getCollege() != null) {
            announcements.addAll(
                announcementRepository.findTop10ByCollegeIdAndTargetScopeOrderByPublishedAtDesc(
                    student.getCollege().getId(), "COLLEGE"
                )
            );
        }
        data.put("recentAnnouncements", announcements);

        // Strict Branch-Specific HOD Notices: ONLY students of exact college + branch receive these
        List<Announcement> branchNotices = List.of();
        if (student.getCollege() != null && student.getBranch() != null) {
            branchNotices = announcementRepository.findByCollegeIdAndBranchIdAndTargetScopeOrderByPublishedAtDesc(
                student.getCollege().getId(),
                student.getBranch().getId(),
                "BRANCH"
            );
        }
        data.put("branchNotices", branchNotices);

        return data;
    }

    /**
     * Multi-tenant HOD Dashboard: Department attendance distribution, detention risks, pending approvals.
     */
    @Transactional(readOnly = true)
    public Map<String, Object> getHodDashboard() {
        Long collegeId = TenantContext.getRequiredCollegeId();
        Long branchId = TenantContext.getRequiredBranchId();

        Map<String, Object> data = new HashMap<>();
        List<Student> students = studentRepository.findByCollegeIdAndBranchId(collegeId, branchId);
        List<Attendance> detentionRisks = attendanceRepository.findByCollegeIdAndBranchIdAndDetentionRiskTrue(collegeId, branchId);
        List<StudentApproval> pendingApprovals = studentApprovalRepository.findByCollegeIdAndBranchIdAndStatus(collegeId, branchId, UserStatus.PENDING);
        Double avgRaw = attendanceRepository.findAverageExamEligibilityByDepartment(collegeId, branchId);

        data.put("totalStudentsCount", students.size());
        data.put("detentionRiskCount", detentionRisks.size());
        data.put("pendingApprovalsCount", pendingApprovals.size());
        long pendingCertificates = certificateApplicationRepository != null
            ? certificateApplicationRepository.countByCollegeIdAndBranchIdAndStatusIn(
                collegeId,
                branchId,
                List.of(CertificateStatus.SUBMITTED, CertificateStatus.UNDER_REVIEW, CertificateStatus.APPROVED)
            )
            : 0L;
        data.put("pendingCertificatesCount", pendingCertificates);
        long openComplaints = studentComplaintRepository != null
            ? studentComplaintRepository.countByCollegeIdAndBranchIdAndStatusIn(
                collegeId,
                branchId,
                List.of("SUBMITTED", "UNDER_REVIEW", "ACTION_REQUIRED")
            )
            : 0L;
        data.put("openComplaintsCount", openComplaints);
        data.put("branchNotices",
            announcementRepository.findByCollegeIdAndBranchIdAndTargetScopeOrderByPublishedAtDesc(
                collegeId, branchId, "BRANCH"
            )
        );
        data.put("students", students);
        data.put("detentionRisks", detentionRisks);
        data.put("pendingApprovals", pendingApprovals);
        data.put("departmentAverageAttendance",
            BigDecimal.valueOf(avgRaw != null ? avgRaw : 0.0).setScale(2, RoundingMode.HALF_UP));

        return data;
    }

    /**
     * Admin Overview Dashboard: uses SQL COUNT(*) instead of loading all attendance rows into memory.
     */
    @Transactional(readOnly = true)
    public Map<String, Object> getAdminDashboard() {
        Map<String, Object> data = new HashMap<>();
        data.put("pendingHodApprovals", hodApprovalRepository.findByStatus(UserStatus.PENDING));
        data.put("totalStudents", studentRepository.count());
        data.put("totalDetentionRisks", attendanceRepository.countByDetentionRiskTrue());
        return data;
    }
}
