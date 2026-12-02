package com.polyconnect.service;

import com.polyconnect.dto.CertificateDtos.CertificateApplicationRequest;
import com.polyconnect.dto.CertificateDtos.CertificateApplicationResponse;
import com.polyconnect.dto.CertificateDtos.HodCertificateActionRequest;
import com.polyconnect.entity.*;
import com.polyconnect.exception.TenantAccessDeniedException;
import com.polyconnect.repository.CertificateApplicationRepository;
import com.polyconnect.repository.StudentRepository;
import com.polyconnect.repository.UserRepository;
import com.polyconnect.security.UserPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class CertificateApplicationServiceTest {

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    private void authenticateAs(Long id, String username, Role role, Long collegeId, Long branchId) {
        UserPrincipal principal = new UserPrincipal(
            id,
            username,
            username + "@test.edu",
            "pass",
            role,
            UserStatus.APPROVED,
            collegeId,
            "047",
            branchId,
            "CS",
            List.of(new SimpleGrantedAuthority("ROLE_" + role.name()))
        );
        SecurityContextHolder.getContext().setAuthentication(
            new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities())
        );
    }

    @Test
    void submitRoutesToDepartmentHodAndSendsHodEmail() {
        CertificateApplicationRepository certRepo = mock(CertificateApplicationRepository.class);
        StudentRepository studentRepo = mock(StudentRepository.class);
        UserRepository userRepo = mock(UserRepository.class);
        NotificationService notifService = mock(NotificationService.class);
        EmailService emailService = mock(EmailService.class);

        College college = new College("047", "Govt Polytechnic", "Hyd", "Hyderabad");
        college.setId(10L);
        Branch branch = new Branch("CS", "Computer Engineering", "CSE");
        branch.setId(20L);

        Student student = new Student();
        student.setId(101L);
        student.setPin("24047-CS-023");
        student.setFullName("Mandala Sanath");
        student.setEmail("student@example.com");
        student.setCurrentSemester("4SEM");
        student.setCollege(college);
        student.setBranch(branch);

        Hod hod = new Hod();
        hod.setId(201L);
        hod.setFullName("Dr. Ramesh Rao");
        hod.setEmail("hod.cse@college.edu.in");
        hod.setStatus(UserStatus.APPROVED);
        hod.setCollege(college);
        hod.setBranch(branch);

        when(studentRepo.findById(101L)).thenReturn(Optional.of(student));
        when(userRepo.findByCollegeIdAndBranchIdAndRole(10L, 20L, Role.HOD)).thenReturn(List.of(hod));
        when(emailService.isEmailConfigured()).thenReturn(true);
        when(certRepo.save(any(CertificateApplication.class))).thenAnswer(inv -> {
            CertificateApplication c = inv.getArgument(0);
            c.setId(9001L);
            return c;
        });

        authenticateAs(101L, "24047-CS-023", Role.STUDENT, 10L, 20L);

        CertificateApplicationService service = new CertificateApplicationService(
            certRepo, studentRepo, userRepo, notifService, emailService, Runnable::run
        );

        CertificateApplicationResponse res = service.submitApplication(
            new CertificateApplicationRequest("BONAFIDE", "Scholarship Renewal", "2025-2026", "4SEM", "Urgent")
        );

        assertEquals(9001L, res.id());
        assertEquals(CertificateStatus.SUBMITTED, res.status());
        assertEquals("Dr. Ramesh Rao", res.assignedHodName());
        assertTrue(res.hodEmailNotified());
        assertNotNull(res.forwardedToHodAt());

        verify(notifService, times(1)).sendNotification(
            eq(hod), contains("Bonafide"), contains("24047-CS-023"), eq("CERTIFICATE_REQUEST"), eq("/hod/certificates")
        );
        verify(emailService, times(1)).sendEmail(
            eq("hod.cse@college.edu.in"),
            contains("24047-CS-023"),
            contains("Scholarship Renewal")
        );
    }

    @Test
    void hodReadyStatusSendsCollectionMessageAndEmailToStudent() {
        CertificateApplicationRepository certRepo = mock(CertificateApplicationRepository.class);
        StudentRepository studentRepo = mock(StudentRepository.class);
        UserRepository userRepo = mock(UserRepository.class);
        NotificationService notifService = mock(NotificationService.class);
        EmailService emailService = mock(EmailService.class);

        College college = new College("047", "Govt Polytechnic Masab Tank", "Hyd", "Hyderabad");
        college.setId(10L);
        Branch branch = new Branch("CS", "Computer Engineering", "CSE");
        branch.setId(20L);

        Student student = new Student();
        student.setId(101L);
        student.setPin("24047-CS-023");
        student.setFullName("Mandala Sanath");
        student.setEmail("student@example.com");
        student.setCollege(college);
        student.setBranch(branch);

        User hodUser = new Hod();
        hodUser.setId(201L);
        hodUser.setFullName("Dr. Ramesh Rao");

        CertificateApplication existing = new CertificateApplication();
        existing.setId(9001L);
        existing.setApplicationNumber("CERT-20261202-ABC123");
        existing.setStudent(student);
        existing.setCollege(college);
        existing.setBranch(branch);
        existing.setCertificateType("BONAFIDE");
        existing.setPurpose("Scholarship Renewal");
        existing.setStatus(CertificateStatus.SUBMITTED);

        when(certRepo.findById(9001L)).thenReturn(Optional.of(existing));
        when(userRepo.findById(201L)).thenReturn(Optional.of(hodUser));
        when(certRepo.save(any(CertificateApplication.class))).thenAnswer(inv -> inv.getArgument(0));

        authenticateAs(201L, "hod@college.edu", Role.HOD, 10L, 20L);

        CertificateApplicationService service = new CertificateApplicationService(
            certRepo, studentRepo, userRepo, notifService, emailService, Runnable::run
        );

        CertificateApplicationResponse res = service.updateApplicationStatus(
            9001L,
            new HodCertificateActionRequest(CertificateStatus.READY_FOR_COLLECTION, "Signed by Principal", null)
        );

        assertEquals(CertificateStatus.READY_FOR_COLLECTION, res.status());
        assertNotNull(res.readyAt());
        assertTrue(res.collectionMessage().contains("Please collect your Bonafide / Study Certificate"));
        assertTrue(res.collectionMessage().contains("Computer Engineering HOD Office"));

        verify(notifService, times(1)).sendNotification(
            eq(student), contains("Ready for Collection"), contains("Please collect your"), eq("CERTIFICATE_STATUS"), eq("/student/certificates")
        );
        verify(emailService, times(1)).sendEmail(
            eq("student@example.com"),
            contains("Ready for Collection"),
            contains("Please collect your certificate from")
        );
    }

    @Test
    void hodFromAnotherCollegeCannotUpdateCertificate() {
        CertificateApplicationRepository certRepo = mock(CertificateApplicationRepository.class);
        StudentRepository studentRepo = mock(StudentRepository.class);
        UserRepository userRepo = mock(UserRepository.class);
        NotificationService notifService = mock(NotificationService.class);
        EmailService emailService = mock(EmailService.class);

        College college = new College("047", "College A", "Hyd", "Hyd");
        college.setId(10L);
        Branch branch = new Branch("CS", "CSE", "CSE");
        branch.setId(20L);

        CertificateApplication app = new CertificateApplication();
        app.setId(55L);
        app.setCollege(college);
        app.setBranch(branch);

        when(certRepo.findById(55L)).thenReturn(Optional.of(app));
        authenticateAs(999L, "otherhod@college.edu", Role.HOD, 99L, 20L);

        CertificateApplicationService service = new CertificateApplicationService(
            certRepo, studentRepo, userRepo, notifService, emailService, Runnable::run
        );

        assertThrows(TenantAccessDeniedException.class, () ->
            service.updateApplicationStatus(55L, new HodCertificateActionRequest(CertificateStatus.APPROVED, null, null))
        );
    }
}
