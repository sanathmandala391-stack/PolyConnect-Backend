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
import java.util.stream.Collectors;

@Service
public class SeniorConnectService {

    private static final int MAX_FINAL_YEAR_MENTORS = 100;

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

    /**
     * Fetches available mentors in 2 targeted queries (eliminates full-table Student scan + 2N+1 findById loops).
     */
    @Transactional(readOnly = true)
    public List<SeniorProfile> getAvailableMentors(Long currentUserId) {
        List<SeniorProfile> existingProfiles = seniorProfileRepository.findAllAvailableWithUserAndOrg()
            .stream()
            .filter(p -> p.getUser() != null && !p.getUser().getId().equals(currentUserId))
            .toList();

        List<Student> finalYearStudents = studentRepository.findApprovedFinalYearStudents(
            currentUserId, PageRequest.of(0, MAX_FINAL_YEAR_MENTORS)
        );

        Map<Long, String> studentSemMap = finalYearStudents.stream()
            .collect(Collectors.toMap(Student::getId, Student::getCurrentSemester, (a, b) -> a));

        Set<Long> existingUserIds = new HashSet<>();
        for (SeniorProfile sp : existingProfiles) {
            User u = sp.getUser();
            if (u != null) {
                existingUserIds.add(u.getId());
                if (studentSemMap.containsKey(u.getId())) {
                    sp.setSemester(studentSemMap.get(u.getId()));
                }
                if (u.getBranch() != null) sp.setBranchName(u.getBranch().getName());
                if (u.getCollege() != null) sp.setCollegeName(u.getCollege().getName());
            }
        }

        List<SeniorProfile> result = new ArrayList<>(existingProfiles);
        for (Student s : finalYearStudents) {
            if (existingUserIds.contains(s.getId())) continue;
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
        return chatRoomRepository.findByMentorIdAndStudentId(mentor.getId(), student.getId())
            .orElseGet(() -> {
                ChatRoom room = new ChatRoom(mentor, student, topic != null ? topic : "Mentorship Guidance");
                return chatRoomRepository.save(room);
            });
    }

    @Transactional(readOnly = true)
    public List<ChatRoom> getUserChatRooms(Long userId) {
        return chatRoomRepository.findByMentorIdOrStudentId(userId, userId);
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
