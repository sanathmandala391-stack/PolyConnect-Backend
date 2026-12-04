package com.polyconnect.entity;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.persistence.*;
import java.time.LocalDateTime;
import java.time.ZoneId;

@JsonIgnoreProperties({"hibernateLazyInitializer", "handler"})
@Entity
@Table(name = "chat_messages")
public class ChatMessage {

    private static final ZoneId IST_ZONE = ZoneId.of("Asia/Kolkata");

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "room_id", nullable = false)
    private ChatRoom room;

    @ManyToOne(fetch = FetchType.EAGER)
    @JoinColumn(name = "sender_id", nullable = false)
    private User sender;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String content;

    @Column(name = "is_read", nullable = false)
    private Boolean isRead = false;

    @Column(name = "sent_at", updatable = false)
    private LocalDateTime sentAt = LocalDateTime.now(IST_ZONE);

    public ChatMessage() {}

    public ChatMessage(ChatRoom room, User sender, String content) {
        this.room = room;
        this.sender = sender;
        this.content = content;
        this.isRead = false;
        this.sentAt = LocalDateTime.now(IST_ZONE);
    }

    @PrePersist
    public void onPrePersist() {
        if (this.sentAt == null) {
            this.sentAt = LocalDateTime.now(IST_ZONE);
        }
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public ChatRoom getRoom() { return room; }
    public void setRoom(ChatRoom room) { this.room = room; }

    public User getSender() { return sender; }
    public void setSender(User sender) { this.sender = sender; }

    public String getContent() { return content; }
    public void setContent(String content) { this.content = content; }

    @JsonProperty("isRead")
    public Boolean getIsRead() { return isRead; }
    public Boolean isRead() { return isRead; }
    public void setIsRead(Boolean isRead) { this.isRead = isRead != null ? isRead : false; }

    public LocalDateTime getSentAt() { return sentAt; }
    public void setSentAt(LocalDateTime sentAt) { this.sentAt = sentAt; }

    @JsonProperty("sentAtIso")
    public String getSentAtIso() {
        return sentAt != null ? sentAt.atZone(IST_ZONE).toOffsetDateTime().toString() : null;
    }

    @JsonProperty("sentAtEpochMs")
    public Long getSentAtEpochMs() {
        return sentAt != null ? sentAt.atZone(IST_ZONE).toInstant().toEpochMilli() : null;
    }
}