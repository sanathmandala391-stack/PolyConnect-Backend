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
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class SeniorConnectService {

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

    public List<SeniorProfile> getAvailableMentors(Long currentUserId) {
        // 1. Fetch explicitly saved senior profiles, filtering out any students who are not in final year (5th & 6th sem)
        List<SeniorProfile> existingProfiles = seniorProfileRepository.findAll().stream()
                .filter(p -> p.getUser() != null && !p.getUser().getId().equals(currentUserId))
                .filter(p -> {
                    Long uid = p.getUser().getId();
                    return studentRepository.findById(uid).map(student -> {
                        return isFinalYearSemester(student.getCurrentSemester());
                    }).orElse(true); // Non-student mentors (alumni, faculty) are preserved
                })
                .toList();

        // 2. Also automatically include all registered 5th and 6th semester (final year) students
        // who are available for mentorship so they appear in Senior Connect
        Set<Long> existingUserIds = existingProfiles.stream()
                .map(p -> p.getUser().getId())
                .collect(Collectors.toSet());

        List<Student> finalYearStudents = studentRepository.findAll().stream()
                .filter(s -> !s.getId().equals(currentUserId))
                .filter(s -> !existingUserIds.contains(s.getId()))
                .filter(s -> isFinalYearSemester(s.getCurrentSemester()))
                .toList();

        List<SeniorProfile> dynamicProfiles = finalYearStudents.stream().map(s -> {
            SeniorProfile sp = new SeniorProfile();
            sp.setUser(s);
            String semClean = s.getCurrentSemester() != null ? s.getCurrentSemester().replaceAll("[^0-9]", "") : "5";
            sp.setDesignation("Final Year Student (Semester " + semClean + ")");
            String branchName = s.getBranch() != null ? s.getBranch().getName() : "Diploma Core";
            sp.setSkills(branchName + " • ECET Preparation & Academic Doubts");
            String colName = s.getCollege() != null ? s.getCollege().getName() : "Government Polytechnic";
            sp.setCurrentCompanyOrCollege(colName);
            sp.setBio("Final year " + branchName + " diploma student at " + colName + ". Available for mentorship and doubt clarification.");
            sp.setAvailableForMentorship(true);
            sp.setSemester(s.getCurrentSemester());
            sp.setBranchName(branchName);
            sp.setCollegeName(colName);
            return sp;
        }).toList();

        List<SeniorProfile> result = new ArrayList<>(existingProfiles);
        result.addAll(dynamicProfiles);

        // Populate semester, branchName, and collegeName on all profiles
        for (SeniorProfile sp : result) {
            if (sp.getUser() != null) {
                studentRepository.findById(sp.getUser().getId()).ifPresent(st -> {
                    sp.setSemester(st.getCurrentSemester());
                });
                if (sp.getUser().getBranch() != null) {
                    sp.setBranchName(sp.getUser().getBranch().getName());
                }
                if (sp.getUser().getCollege() != null) {
                    sp.setCollegeName(sp.getUser().getCollege().getName());
                }
            }
        }

        return result;
    }

    private boolean isFinalYearSemester(String sem) {
        if (sem == null) return false;
        String s = sem.trim().toUpperCase();
        return s.equals("5SEM") || s.equals("6SEM") ||
               s.equals("5") || s.equals("6") ||
               s.contains("5") || s.contains("6");
    }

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

    public List<ChatRoom> getUserChatRooms(Long userId) {
        return chatRoomRepository.findByMentorIdOrStudentId(userId, userId);
    }

    @Transactional
    public List<ChatMessage> getMessagesAndMarkRead(Long roomId, Long currentUserId) {
        List<ChatMessage> messages = chatMessageRepository.findByRoomIdOrderBySentAtAsc(roomId);
        boolean anyMarked = false;

        for (ChatMessage m : messages) {
            if (m.getSender() != null && !m.getSender().getId().equals(currentUserId)) {
                if (m.getIsRead() == null || !m.getIsRead()) {
                    m.setIsRead(true);
                    anyMarked = true;
                }
            }
        }

        if (anyMarked) {
            chatMessageRepository.saveAll(messages);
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

        // Broadcast to live WebSocket topic
        messagingTemplate.convertAndSend("/topic/room/" + roomId, saved);

        return saved;
    }
}