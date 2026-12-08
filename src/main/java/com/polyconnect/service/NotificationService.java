package com.polyconnect.service;

import com.polyconnect.entity.Notification;
import com.polyconnect.entity.User;
import com.polyconnect.exception.ResourceNotFoundException;
import com.polyconnect.exception.TenantAccessDeniedException;
import com.polyconnect.repository.NotificationRepository;
import com.polyconnect.security.UserPrincipal;
import org.springframework.data.domain.PageRequest;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class NotificationService {

    private final NotificationRepository notificationRepository;
    private final SimpMessagingTemplate messagingTemplate;

    public NotificationService(NotificationRepository notificationRepository, SimpMessagingTemplate messagingTemplate) {
        this.notificationRepository = notificationRepository;
        this.messagingTemplate = messagingTemplate;
    }

    @Transactional(readOnly = true)
    public List<Notification> getUserNotifications(Long userId) {
        return getUserNotifications(userId, 0, 50);
    }

    @Transactional(readOnly = true)
    public List<Notification> getUserNotifications(Long userId, int page, int size) {
        return getUserNotifications(userId, null, page, size);
    }

    @Transactional(readOnly = true)
    public List<Notification> getUserNotifications(Long userId, String category, int page, int size) {
        int safePage = Math.max(0, page);
        int safeSize = Math.min(Math.max(1, size), 100);
        if (category != null && !category.isBlank() && !"ALL".equalsIgnoreCase(category.trim())) {
            return notificationRepository.findByUserIdAndCategoryOrderByCreatedAtDesc(
                userId,
                category.trim().toUpperCase(),
                PageRequest.of(safePage, safeSize)
            );
        }
        return notificationRepository.findByUserIdOrderByCreatedAtDesc(userId, PageRequest.of(safePage, safeSize));
    }

    @Transactional(readOnly = true)
    public long getUnreadCount(Long userId) {
        return notificationRepository.countByUserIdAndReadFalse(userId);
    }

    @Transactional
    public Notification markAsRead(Long notificationId) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        Long userId = (auth != null && auth.isAuthenticated() && auth.getPrincipal() instanceof UserPrincipal up)
            ? up.getId()
            : null;
        return markAsReadForUser(notificationId, userId);
    }

    @Transactional
    public Notification markAsReadForUser(Long notificationId, Long currentUserId) {
        Notification notification = notificationRepository.findById(notificationId)
            .orElseThrow(() -> new ResourceNotFoundException("Notification #" + notificationId + " not found."));
        if (currentUserId != null && notification.getUser() != null
            && !currentUserId.equals(notification.getUser().getId())) {
            throw new TenantAccessDeniedException("You are not authorized to access another user's notification.");
        }
        notification.setRead(true);
        return notificationRepository.save(notification);
    }

    @Transactional
    public void markAllAsRead(Long userId) {
        List<Notification> unread = notificationRepository.findByUserIdAndReadFalseOrderByCreatedAtDesc(userId);
        if (unread.isEmpty()) return;
        unread.forEach(n -> n.setRead(true));
        notificationRepository.saveAll(unread);
    }

    @Transactional
    public Notification sendNotification(User user, String title, String message, String type, String actionUrl) {
        Notification notification = new Notification(user, title, message, type, actionUrl);
        return dispatchPreparedNotification(notification);
    }

    @Transactional
    public Notification dispatchPreparedNotification(Notification notification) {
        Notification saved = notificationRepository.save(notification);
        if (saved.getUser() != null && saved.getUser().getId() != null) {
            messagingTemplate.convertAndSend("/topic/user/" + saved.getUser().getId() + "/notifications", saved);
        }
        return saved;
    }
}
