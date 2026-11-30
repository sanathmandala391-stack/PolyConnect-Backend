package com.polyconnect.ai.dto;

public class AiChatRequest {
    private String message;
    private Long conversationId;
    private String base64Attachment; // For academic doubts / problem image / PDF

    public AiChatRequest() {}

    public AiChatRequest(String message, Long conversationId) {
        this.message = message;
        this.conversationId = conversationId;
    }

    public String getMessage() { return message; }
    public void setMessage(String message) { this.message = message; }

    public Long getConversationId() { return conversationId; }
    public void setConversationId(Long conversationId) { this.conversationId = conversationId; }

    public String getBase64Attachment() { return base64Attachment; }
    public void setBase64Attachment(String base64Attachment) { this.base64Attachment = base64Attachment; }
}
