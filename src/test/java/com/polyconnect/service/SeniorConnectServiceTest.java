package com.polyconnect.service;

import com.polyconnect.entity.Branch;
import com.polyconnect.entity.ChatRoom;
import com.polyconnect.entity.SeniorProfile;
import com.polyconnect.entity.Student;
import com.polyconnect.repository.ChatMessageRepository;
import com.polyconnect.repository.ChatRoomRepository;
import com.polyconnect.repository.SeniorProfileRepository;
import com.polyconnect.repository.StudentRepository;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Pageable;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class SeniorConnectServiceTest {

    private Branch makeBranch(long id, String code, String name) {
        Branch b = new Branch(code, name, name);
        b.setId(id);
        return b;
    }

    private Student makeStudent(long id, String sem, String name, Branch branch, String pin) {
        Student s = new Student();
        s.setId(id);
        s.setCurrentSemester(sem);
        s.setFullName(name);
        s.setBranch(branch);
        s.setPin(pin);
        return s;
    }

    @Test
    void finalYearStudentSeesOnlySameBranchJuniorsAndNoPeers() {
        SeniorProfileRepository spRepo = mock(SeniorProfileRepository.class);
        StudentRepository studentRepo = mock(StudentRepository.class);
        ChatRoomRepository crRepo = mock(ChatRoomRepository.class);
        ChatMessageRepository cmRepo = mock(ChatMessageRepository.class);
        SimpMessagingTemplate ws = mock(SimpMessagingTemplate.class);

        Branch cs = makeBranch(1L, "CS", "Computer Engineering");
        Branch ec = makeBranch(2L, "EC", "Electronics & Communication");

        Student peer5SemCs = makeStudent(20L, "5SEM", "Peer CS Senior", cs, "24047-CS-020");
        SeniorProfile peerProfile = new SeniorProfile();
        peerProfile.setUser(peer5SemCs);
        peerProfile.setSemester("5SEM");

        Student junior3SemCs = makeStudent(31L, "3SEM", "Junior CS", cs, "25047-CS-031");
        Student junior2SemEc = makeStudent(32L, "2SEM", "Junior EC", ec, "25047-EC-032");

        when(studentRepo.findSemesterById(10L)).thenReturn(Optional.of("5SEM"));
        when(studentRepo.findBranchIdByStudentId(10L)).thenReturn(Optional.of(1L));
        when(studentRepo.findBranchCodeByStudentId(10L)).thenReturn(Optional.of("CS"));
        when(spRepo.findAllAvailableWithUserAndOrg()).thenReturn(List.of(peerProfile));
        when(studentRepo.findApprovedBelowFinalYearStudentsByBranch(eq(10L), eq(1L), any(Pageable.class)))
                .thenReturn(List.of(junior3SemCs, junior2SemEc));

        SeniorConnectService service = new SeniorConnectService(spRepo, studentRepo, crRepo, cmRepo, ws);
        List<SeniorProfile> results = service.getAvailableMentors(10L);

        assertEquals(1, results.size(), "5th/6th sem student must see only juniors of their own branch and no 5th/6th peers");
        assertEquals(31L, results.get(0).getUser().getId());
        verify(studentRepo, never()).findApprovedFinalYearStudents(any(), any(Pageable.class));
        verify(studentRepo, never()).findApprovedFinalYearStudentsByBranch(any(), any(), any(Pageable.class));
    }

    @Test
    void juniorStudentSeesOnlyFinalYearSeniorsOfSameBranch() {
        SeniorProfileRepository spRepo = mock(SeniorProfileRepository.class);
        StudentRepository studentRepo = mock(StudentRepository.class);
        ChatRoomRepository crRepo = mock(ChatRoomRepository.class);
        ChatMessageRepository cmRepo = mock(ChatMessageRepository.class);
        SimpMessagingTemplate ws = mock(SimpMessagingTemplate.class);

        Branch cs = makeBranch(1L, "CS", "Computer Engineering");
        Branch ec = makeBranch(2L, "EC", "Electronics & Communication");

        Student senior5SemCs = makeStudent(20L, "5SEM", "Final Year CS Mentor", cs, "24047-CS-020");
        Student senior5SemEc = makeStudent(21L, "5SEM", "Final Year EC Mentor", ec, "24047-EC-021");

        when(studentRepo.findSemesterById(30L)).thenReturn(Optional.of("3SEM"));
        when(studentRepo.findBranchIdByStudentId(30L)).thenReturn(Optional.of(1L));
        when(studentRepo.findBranchCodeByStudentId(30L)).thenReturn(Optional.of("CS"));
        when(spRepo.findAllAvailableWithUserAndOrg()).thenReturn(List.of());
        when(studentRepo.findApprovedFinalYearStudentsByBranch(eq(30L), eq(1L), any(Pageable.class)))
                .thenReturn(List.of(senior5SemCs, senior5SemEc));

        SeniorConnectService service = new SeniorConnectService(spRepo, studentRepo, crRepo, cmRepo, ws);
        List<SeniorProfile> mentors = service.getAvailableMentors(30L);

        assertEquals(1, mentors.size());
        assertEquals(20L, mentors.get(0).getUser().getId());
    }

    @Test
    void enforcesSemesterAndSameBranchRulesInChatRoom() {
        SeniorProfileRepository spRepo = mock(SeniorProfileRepository.class);
        StudentRepository studentRepo = mock(StudentRepository.class);
        ChatRoomRepository crRepo = mock(ChatRoomRepository.class);
        ChatMessageRepository cmRepo = mock(ChatMessageRepository.class);
        SimpMessagingTemplate ws = mock(SimpMessagingTemplate.class);

        SeniorConnectService service = new SeniorConnectService(spRepo, studentRepo, crRepo, cmRepo, ws);

        Branch cs = makeBranch(1L, "CS", "Computer Engineering");
        Branch ec = makeBranch(2L, "EC", "Electronics & Communication");

        Student sem5Cs = makeStudent(1L, "5SEM", "Sem5 CS", cs, "24047-CS-001");
        Student sem6Cs = makeStudent(2L, "6SEM", "Sem6 CS", cs, "24047-CS-002");
        Student sem3Cs = makeStudent(3L, "3SEM", "Sem3 CS", cs, "25047-CS-003");
        Student sem2Cs = makeStudent(4L, "2SEM", "Sem2 CS", cs, "25047-CS-004");
        Student sem5Ec = makeStudent(5L, "5SEM", "Sem5 EC", ec, "24047-EC-005");

        // 5th/6th <-> 5th/6th blocked
        assertThrows(IllegalArgumentException.class, () -> service.getOrCreateChatRoom(sem6Cs, sem5Cs, "ECET"));
        // 5th/6th initiating with junior blocked
        assertThrows(IllegalArgumentException.class, () -> service.getOrCreateChatRoom(sem3Cs, sem5Cs, "Doubts"));
        // Junior connecting to junior blocked
        assertThrows(IllegalArgumentException.class, () -> service.getOrCreateChatRoom(sem2Cs, sem3Cs, "Doubts"));
        // Cross-branch (CS junior -> EC senior) blocked
        assertThrows(IllegalArgumentException.class, () -> service.getOrCreateChatRoom(sem5Ec, sem3Cs, "ECET"));

        // Junior (3rd sem CS) connecting to 5th sem CS senior allowed
        when(crRepo.findByMentorIdAndStudentId(1L, 3L)).thenReturn(Optional.empty());
        when(crRepo.save(any(ChatRoom.class))).thenAnswer(inv -> inv.getArgument(0));

        ChatRoom room = service.getOrCreateChatRoom(sem5Cs, sem3Cs, "ECET");
        assertNotNull(room);
        assertEquals(1L, room.getMentor().getId());
        assertEquals(3L, room.getStudent().getId());
    }
}
