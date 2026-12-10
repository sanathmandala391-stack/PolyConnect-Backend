package com.polyconnect.service;

import com.polyconnect.entity.*;
import com.polyconnect.repository.CareerOpportunityRepository;
import com.polyconnect.repository.HodRepository;
import com.polyconnect.repository.StudentComplaintRepository;
import com.polyconnect.repository.StudentRepository;
import com.polyconnect.security.TenantContext;
import com.polyconnect.security.UserPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Pageable;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CareerHubAndComplaintServiceTest {

    @Mock
    private CareerOpportunityRepository careerRepository;
    @Mock
    private StudentComplaintRepository complaintRepository;
    @Mock
    private StudentRepository studentRepository;
    @Mock
    private HodRepository hodRepository;
    @Mock
    private EmailOutboxService emailOutboxService;
    @Mock
    private OneAlertService oneAlertService;

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void careerHubBlocksNonFinalYearStudentsAndUnlocks5th6thSemBranchJobs() {
        CareerHubService service = new CareerHubService(careerRepository);

        Branch csBranch = new Branch();
        csBranch.setId(1L);
        csBranch.setCode("CS");
        csBranch.setName("Computer Engineering");

        Student thirdSemStudent = new Student();
        thirdSemStudent.setId(10L);
        thirdSemStudent.setCurrentSemester("3SEM");
        thirdSemStudent.setBranch(csBranch);

        Map<String, Object> blocked = service.getCareerHubForStudent(thirdSemStudent);
        assertEquals(false, blocked.get("eligible"));
        assertTrue(((List<?>) blocked.get("opportunities")).isEmpty());

        CareerOpportunity csJob = new CareerOpportunity();
        csJob.setTitle("Junior Java Developer");
        csJob.setBranchTags("CS,IT");
        CareerOpportunity mechJob = new CareerOpportunity();
        mechJob.setTitle("CNC Mechanical Trainee");
        mechJob.setBranchTags("ME");

        when(careerRepository.findByActiveTrueOrderByFetchedAtDesc(any(Pageable.class)))
                .thenReturn(List.of(csJob, mechJob));

        Student fifthSemStudent = new Student();
        fifthSemStudent.setId(11L);
        fifthSemStudent.setCurrentSemester("5SEM");
        fifthSemStudent.setBranch(csBranch);

        Map<String, Object> unlocked = service.getCareerHubForStudent(fifthSemStudent);
        assertEquals(true, unlocked.get("eligible"));
        @SuppressWarnings("unchecked")
        List<CareerOpportunity> matched = (List<CareerOpportunity>) unlocked.get("opportunities");
        assertEquals(1, matched.size());
        assertEquals("Junior Java Developer", matched.get(0).getTitle());
    }

    @Test
    void submittingComplaintEmailsExactDepartmentHodAndTracksTicket() {
        ComplaintService service = new ComplaintService(
                complaintRepository, studentRepository, hodRepository, emailOutboxService, oneAlertService
        );

        College college = new College();
        college.setId(47L);
        college.setCode("047");
        college.setName("GPT Masab Tank");

        Branch branch = new Branch();
        branch.setId(5L);
        branch.setCode("CS");
        branch.setName("Computer Science");

        Student student = new Student();
        student.setId(100L);
        student.setPin("24047-CS-023");
        student.setFullName("Aarav Student");
        student.setEmail("student@example.com");
        student.setCollege(college);
        student.setBranch(branch);

        Hod hod = new Hod();
        hod.setId(200L);
        hod.setFullName("Dr. CS HOD");
        hod.setEmail("hod.cs@college.edu");
        hod.setCollege(college);
        hod.setBranch(branch);

        when(studentRepository.findById(100L)).thenReturn(Optional.of(student));
        when(hodRepository.findFirstByCollegeIdAndBranchIdAndStatusIn(eq(47L), eq(5L), any()))
                .thenReturn(Optional.of(hod));
        when(complaintRepository.save(any(StudentComplaint.class))).thenAnswer(inv -> {
            StudentComplaint c = inv.getArgument(0);
            if (c.getId() == null) c.setId(501L);
            return c;
        });

        ComplaintService.ComplaintViewDto dto = service.submitComplaint(
                100L,
                new ComplaintService.CreateComplaintRequest(
                        "ATTENDANCE",
                        "Biometric attendance mismatch on Nov 12",
                        "Present in morning session but marked absent on portal."
                )
        );

        assertNotNull(dto.ticketNumber());
        assertTrue(dto.ticketNumber().startsWith("PC-GRV-"));
        assertEquals("SUBMITTED", dto.status());
        assertTrue(dto.hodEmailNotified());
        verify(emailOutboxService, times(1))
                .enqueueEmail(eq("hod.cs@college.edu"), contains("PC-GRV-"), any(), any(), eq("COMPLAINT_HOD_ALERT"));
        verify(oneAlertService, times(1)).dispatchToUser(eq(hod), any());
    }

    @Test
    void hodCanOnlyRespondToComplaintsWithinOwnDepartment() {
        ComplaintService service = new ComplaintService(
                complaintRepository, studentRepository, hodRepository, emailOutboxService, oneAlertService
        );
        UserPrincipal hodPrincipal = new UserPrincipal(
                200L, "hod_cs", "hod@college.edu", "hash", Role.HOD, UserStatus.APPROVED,
                47L, "047", 5L, "CS", List.of(new SimpleGrantedAuthority("ROLE_HOD"))
        );
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(hodPrincipal, null, hodPrincipal.getAuthorities())
        );

        StudentComplaint ticket = new StudentComplaint();
        ticket.setId(77L);
        ticket.setTicketNumber("PC-GRV-2026-1234");
        ticket.setStudentId(100L);
        ticket.setCollegeId(47L);
        ticket.setBranchId(5L);
        ticket.setSubject("Hall Ticket issue");
        ticket.setDescription("Photo mismatch");
        ticket.setStatus("SUBMITTED");

        when(complaintRepository.findByIdAndCollegeIdAndBranchId(77L, 47L, 5L))
                .thenReturn(Optional.of(ticket));
        when(complaintRepository.save(any(StudentComplaint.class))).thenAnswer(inv -> inv.getArgument(0));
        when(studentRepository.findById(100L)).thenReturn(Optional.empty());

        ComplaintService.ComplaintViewDto updated = service.respondToComplaint(
                77L, new ComplaintService.HodRespondRequest("RESOLVED", "Corrected in SBTET portal.")
        );
        assertEquals("RESOLVED", updated.status());
        assertNotNull(updated.resolvedAt());
    }
}
