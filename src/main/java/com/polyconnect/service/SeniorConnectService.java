package com.polyconnect.service;

import com.polyconnect.entity.ChatMessage;
import com.polyconnect.entity.ChatRoom;
import com.polyconnect.entity.SeniorProfile;
import com.polyconnect.entity.Student;
import com.polyconnect.entity.User;
import com.polyconnect.exception.ResourceNotFoundException;
import com.polyconnect.repository.ChatMessageRepository;
import com.polyconnect.repository.ChatRoomRepository;
import com.polyconnect.repository.SeniorProfileRepository;
import com.polyconnect.repository.StudentRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Service
public class SeniorConnectService {

    private static final int MAX_FINAL_YEAR_MENTORS = 100;
    private static final Pattern PIN_BRANCH_PATTERN = Pattern.compile("^\\d{5}-([A-Z0-9]+)-\\d+$", Pattern.CASE_INSENSITIVE);

    private final SeniorProfileRepository seniorProfileRepository;
    private final StudentRepository studentRepository;
    private final ChatRoomRepository chatRoomRepository;
    private final ChatMessageRepository chatMessageRepository;
    private final SimpMessagingTemplate messagingTemplate;

    public SeniorConnectService(
        SeniorProfileRepository seniorProfileRepository,
        StudentRepository studentRepository,
        ChatRoomRepository chatRoomRepository,
        ChatMessageRepository chatMessageRepository,
        SimpMessagingTemplate messagingTemplate
    ) {
        this.seniorProfileRepository = seniorProfileRepository;
        this.studentRepository = studentRepository;
        this.chatRoomRepository = chatRoomRepository;
        this.chatMessageRepository = chatMessageRepository;
        this.messagingTemplate = messagingTemplate;
    }

    private boolean isFinalYearSemesterCode(String sem) {
        if (sem == null) return false;
        String upper = sem.trim().toUpperCase();
        return upper.contains("5") || upper.contains("6");
    }

    private boolean isFinalYearStudentUser(User u) {
        if (u == null) return false;
        if (u instanceof Student s) {
            return isFinalYearSemesterCode(s.getCurrentSemester());
        }
        return studentRepository.findSemesterById(u.getId())
                .map(this::isFinalYearSemesterCode)
                .orElse(false);
    }

    private boolean isBelowFinalYearStudentUser(User u) {
        if (u == null) return false;
        if (u instanceof Student s) {
            String sem = s.getCurrentSemester();
            return sem != null && !sem.isBlank() && !isFinalYearSemesterCode(sem);
        }
        return studentRepository.findSemesterById(u.getId())
                .map(sem -> !sem.isBlank() && !isFinalYearSemesterCode(sem))
                .orElse(false);
    }

    private Long extractBranchId(User u) {
        return (u != null && u.getBranch() != null) ? u.getBranch().getId() : null;
    }

    private String extractBranchCode(User u) {
        if (u == null) return null;
        if (u.getBranch() != null && u.getBranch().getCode() != null && !u.getBranch().getCode().isBlank()) {
            return u.getBranch().getCode().trim().toUpperCase();
        }
        String pinOrUsername = (u instanceof Student s && s.getPin() != null) ? s.getPin() : u.getUsername();
        if (pinOrUsername != null) {
            Matcher m = PIN_BRANCH_PATTERN.matcher(pinOrUsername.trim());
            if (m.matches()) {
                return m.group(1).toUpperCase();
            }
        }
        return null;
    }

    private boolean matchesRequesterBranch(User candidate, Long reqBranchId, String reqBranchCode) {
        if (reqBranchId == null && (reqBranchCode == null || reqBranchCode.isBlank())) {
            return true;
        }
        Long candBranchId = extractBranchId(candidate);
        String candBranchCode = extractBranchCode(candidate);
        if (reqBranchId != null && candBranchId != null) {
            return reqBranchId.equals(candBranchId);
        }
        if (reqBranchCode != null && candBranchCode != null) {
            return reqBranchCode.equalsIgnoreCase(candBranchCode);
        }
        return false;
    }

    private boolean isSameBranch(User a, User b) {
        Long aId = extractBranchId(a);
        Long bId = extractBranchId(b);
        String aCode = extractBranchCode(a);
        String bCode = extractBranchCode(b);
        if (aId != null && bId != null) {
            return aId.equals(bId);
        }
        if (aCode != null && bCode != null) {
            return aCode.equalsIgnoreCase(bCode);
        }
        return true;
    }

    /**
     * Fetches branch-scoped directory entries in targeted queries:
     * - 5th & 6th semester students: see all approved below-5th/6th sem students & Alumni of their branch ONLY (no 5th/6th sem peers).
     * - Below 5th & 6th semester students (1st-4th sem): see all 5th & 6th semester seniors & Alumni of their branch ONLY.
     */
    @Transactional(readOnly = true)
    public List<SeniorProfile> getAvailableMentors(Long currentUserId) {
        boolean requesterIsFinalYear = studentRepository.findSemesterById(currentUserId)
                .map(this::isFinalYearSemesterCode)
                .orElse(false);

        Long reqBranchId = studentRepository.findBranchIdByStudentId(currentUserId).orElse(null);
        String reqBranchCode = studentRepository.findBranchCodeByStudentId(currentUserId)
                .map(c -> c.trim().toUpperCase())
                .orElse(null);

        List<SeniorProfile> existingProfiles = seniorProfileRepository.findAllAvailableWithUserAndOrg()
            .stream()
            .filter(p -> p.getUser() != null && !p.getUser().getId().equals(currentUserId))
            .filter(p -> matchesRequesterBranch(p.getUser(), reqBranchId, reqBranchCode))
            .filter(p -> requesterIsFinalYear ? !isFinalYearStudentUser(p.getUser()) : !isBelowFinalYearStudentUser(p.getUser()))
            .toList();

        Set<Long> existingUserIds = new HashSet<>();
        for (SeniorProfile sp : existingProfiles) {
            User u = sp.getUser();
            if (u != null) {
                existingUserIds.add(u.getId());
                if (u.getBranch() != null) sp.setBranchName(u.getBranch().getName());
                if (u.getCollege() != null) sp.setCollegeName(u.getCollege().getName());
            }
        }

        if (requesterIsFinalYear) {
            // 5th & 6th sem students: show all approved below-5th/6th sem students of that branch only (no 5th/6th peers)
            List<Student> branchJuniors = (reqBranchId != null)
                ? studentRepository.findApprovedBelowFinalYearStudentsByBranch(
                    currentUserId, reqBranchId, PageRequest.of(0, MAX_FINAL_YEAR_MENTORS)
                )
                : studentRepository.findApprovedBelowFinalYearStudents(
                    currentUserId, PageRequest.of(0, MAX_FINAL_YEAR_MENTORS)
                );

            List<SeniorProfile> result = new ArrayList<>(existingProfiles);
            for (Student s : branchJuniors) {
                if (existingUserIds.contains(s.getId())) continue;
                if (!matchesRequesterBranch(s, reqBranchId, reqBranchCode)) continue;
                SeniorProfile sp = new SeniorProfile();
                sp.setId(s.getId());
                sp.setUser(s);
                String branchName = s.getBranch() != null ? s.getBranch().getName() : "Engineering";
                String colName = s.getCollege() != null ? s.getCollege().getName() : "Polytechnic";
                sp.setCurrentCompanyOrCollege(colName + " (" + branchName + ")");
                sp.setDesignation("Junior Student (" + s.getCurrentSemester() + ")");
                sp.setBio("Student in " + branchName + " (" + s.getCurrentSemester() + ").");
                sp.setSkills(branchName + " • Student");
                sp.setAvailableForMentorship(false);
                sp.setSemester(s.getCurrentSemester());
                sp.setBranchName(branchName);
                sp.setCollegeName(colName);
                result.add(sp);
            }
            return result;
        }

        // Below 5th & 6th sem students: show all approved 5th & 6th sem seniors of that branch only
        List<Student> finalYearStudents = (reqBranchId != null)
            ? studentRepository.findApprovedFinalYearStudentsByBranch(
                currentUserId, reqBranchId, PageRequest.of(0, MAX_FINAL_YEAR_MENTORS)
            )
            : studentRepository.findApprovedFinalYearStudents(
                currentUserId, PageRequest.of(0, MAX_FINAL_YEAR_MENTORS)
            );

        Map<Long, String> studentSemMap = finalYearStudents.stream()
            .filter(s -> matchesRequesterBranch(s, reqBranchId, reqBranchCode))
            .collect(Collectors.toMap(Student::getId, Student::getCurrentSemester, (a, b) -> a));

        for (SeniorProfile sp : existingProfiles) {
            User u = sp.getUser();
            if (u != null && studentSemMap.containsKey(u.getId())) {
                sp.setSemester(studentSemMap.get(u.getId()));
            }
        }

        List<SeniorProfile> result = new ArrayList<>(existingProfiles);
        for (Student s : finalYearStudents) {
            if (existingUserIds.contains(s.getId())) continue;
            if (!matchesRequesterBranch(s, reqBranchId, reqBranchCode)) continue;
            SeniorProfile sp = new SeniorProfile();
            sp.setId(s.getId());
            sp.setUser(s);
            String branchName = s.getBranch() != null ? s.getBranch().getName() : "Engineering";
            String colName = s.getCollege() != null ? s.getCollege().getName() : "Polytechnic";
            sp.setCurrentCompanyOrCollege(colName + " (" + branchName + ")");
            sp.setDesignation("Final Year Senior (" + s.getCurrentSemester() + ")");
            sp.setBio("Final year diploma student ready to assist juniors with SBTET subjects, labs & ECET prep.");
            sp.setSkills(branchName + ", SBTET Curriculum, Labs");
            sp.setAvailableForMentorship(true);
            sp.setSemester(s.getCurrentSemester());
            sp.setBranchName(branchName);
            sp.setCollegeName(colName);
            result.add(sp);
        }

        return result;
    }

    @Transactional(readOnly = true)
    public SeniorProfile getSeniorProfile(Long userId) {
        return seniorProfileRepository.findByUserId(userId)
            .orElseThrow(() -> new ResourceNotFoundException("Senior profile for user #" + userId + " not found."));
    }

    @Transactional
    public SeniorProfile saveSeniorProfile(SeniorProfile profileInput, User user) {
        SeniorProfile profile = seniorProfileRepository.findByUserId(user.getId())
            .orElseGet(() -> {
                SeniorProfile p = new SeniorProfile();
                p.setUser(user);
                return p;
            });

        profile.setCurrentCompanyOrCollege(profileInput.getCurrentCompanyOrCollege());
        profile.setDesignation(profileInput.getDesignation());
        profile.setEcetRank(profileInput.getEcetRank());
        profile.setDiplomaScorePercentage(profileInput.getDiplomaScorePercentage());
        profile.setSkills(profileInput.getSkills());
        profile.setBio(profileInput.getBio());
        profile.setLinkedinUrl(profileInput.getLinkedinUrl());
        profile.setAvailableForMentorship(profileInput.getAvailableForMentorship());

        return seniorProfileRepository.save(profile);
    }

    @Transactional
    public ChatRoom getOrCreateChatRoom(User mentor, User student, String topic) {
        if (mentor.getId().equals(student.getId())) {
            throw new IllegalArgumentException("You cannot start a mentorship session with yourself.");
        }
        boolean requesterIs5Or6 = isFinalYearStudentUser(student);
        boolean mentorIs5Or6 = isFinalYearStudentUser(mentor);
        boolean mentorIsBelow5Or6 = isBelowFinalYearStudentUser(mentor);

        if (requesterIs5Or6 && mentorIs5Or6) {
            throw new IllegalArgumentException(
                "5th and 6th semester students cannot connect with other 5th/6th semester students. Only below 5th/6th semester students (1st–4th sem) can connect with 5th/6th semester seniors."
            );
        }
        if (requesterIs5Or6 && mentorIsBelow5Or6) {
            throw new IllegalArgumentException(
                "5th and 6th semester seniors act as mentors; junior students (1st–4th sem) must initiate the mentorship request."
            );
        }
        if (!requesterIs5Or6 && mentorIsBelow5Or6) {
            throw new IllegalArgumentException(
                "Mentorship connections are only allowed with 5th/6th semester seniors or alumni mentors."
            );
        }
        if (!isSameBranch(mentor, student)) {
            throw new IllegalArgumentException(
                "Mentorship connections are restricted to students and seniors within the same branch."
            );
        }

        return chatRoomRepository.findByMentorIdAndStudentId(mentor.getId(), student.getId())
            .orElseGet(() -> {
                ChatRoom room = new ChatRoom(mentor, student, topic != null ? topic : "Mentorship Guidance");
                return chatRoomRepository.save(room);
            });
    }

    @Transactional(readOnly = true)
    public List<ChatRoom> getUserChatRooms(Long userId) {
        List<ChatRoom> allRooms = chatRoomRepository.findByMentorIdOrStudentId(userId, userId);
        // Filter out legacy peer rooms and cross-branch rooms
        return allRooms.stream()
            .filter(r -> !(isFinalYearStudentUser(r.getMentor()) && isFinalYearStudentUser(r.getStudent())))
            .filter(r -> isSameBranch(r.getMentor(), r.getStudent()))
            .toList();
    }

    @Transactional
    public List<ChatMessage> getMessagesAndMarkRead(Long roomId, Long currentUserId) {
        List<ChatMessage> messages = chatMessageRepository.findByRoomIdOrderBySentAtAsc(roomId);
        List<ChatMessage> updated = new ArrayList<>();

        for (ChatMessage m : messages) {
            if (m.getSender() != null && !m.getSender().getId().equals(currentUserId)) {
                if (m.getIsRead() == null || !m.getIsRead()) {
                    m.setIsRead(true);
                    updated.add(m);
                }
            }
        }

        if (!updated.isEmpty()) {
            chatMessageRepository.saveAll(updated);
            try {
                Map<String, Object> readEvent = new HashMap<>();
                readEvent.put("type", "MESSAGES_READ");
                readEvent.put("roomId", roomId);
                readEvent.put("readBy", currentUserId);
                messagingTemplate.convertAndSend("/topic/room/" + roomId, readEvent);
            } catch (Exception ignored) {}
        }

        return messages;
    }

    @Transactional(readOnly = true)
    public List<ChatMessage> getMessages(Long roomId) {
        return chatMessageRepository.findByRoomIdOrderBySentAtAsc(roomId);
    }

    @Transactional
    public ChatMessage sendMessage(Long roomId, User sender, String content) {
        ChatRoom room = chatRoomRepository.findById(roomId)
            .orElseThrow(() -> new ResourceNotFoundException("Chat Room #" + roomId + " not found."));

        ChatMessage message = new ChatMessage(room, sender, content);
        message.setIsRead(false);
        ChatMessage saved = chatMessageRepository.save(message);

        messagingTemplate.convertAndSend("/topic/room/" + roomId, saved);

        return saved;
    }
}
