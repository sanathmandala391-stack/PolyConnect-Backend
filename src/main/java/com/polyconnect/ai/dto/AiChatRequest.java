package com.polyconnect.ai.dto;

import java.util.List;
import java.util.Map;

public class AiChatRequest {
    private String message;
    private Long conversationId;
    private Boolean stateless;
    private String base64Attachment; // For academic doubts / problem image / PDF
    private List<Map<String, String>> recentMessages; // Client-side cached turns for follow-up continuity

    public AiChatRequest() {}

    public AiChatRequest(String message, Long conversationId) {
        this.message = message;
        this.conversationId = conversationId;
    }

    public String getMessage() { return message; }
    public void setMessage(String message) { this.message = message; }

    public Long getConversationId() { return conversationId; }
    public void setConversationId(Long conversationId) { this.conversationId = conversationId; }

    public Boolean getStateless() { return stateless; }
    public void setStateless(Boolean stateless) { this.stateless = stateless; }

    public String getBase64Attachment() { return base64Attachment; }
    public void setBase64Attachment(String base64Attachment) { this.base64Attachment = base64Attachment; }

    public List<Map<String, String>> getRecentMessages() { return recentMessages; }
    public void setRecentMessages(List<Map<String, String>> recentMessages) { this.recentMessages = recentMessages; }
}
