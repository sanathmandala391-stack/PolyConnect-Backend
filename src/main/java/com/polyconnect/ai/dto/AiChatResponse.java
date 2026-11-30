package com.polyconnect.ai.dto;

import java.util.List;

public class AiChatResponse {
    private Long conversationId;
    private String response;
    private List<String> toolsInvoked;
    private boolean actionConfirmed;

    public AiChatResponse() {}

    public AiChatResponse(Long conversationId, String response, List<String> toolsInvoked) {
        this.conversationId = conversationId;
        this.response = response;
        this.toolsInvoked = toolsInvoked;
        this.actionConfirmed = false;
    }

    public Long getConversationId() { return conversationId; }
    public void setConversationId(Long conversationId) { this.conversationId = conversationId; }

    public String getResponse() { return response; }
    public void setResponse(String response) { this.response = response; }

    public List<String> getToolsInvoked() { return toolsInvoked; }
    public void setToolsInvoked(List<String> toolsInvoked) { this.toolsInvoked = toolsInvoked; }

    public boolean isActionConfirmed() { return actionConfirmed; }
    public void setActionConfirmed(boolean actionConfirmed) { this.actionConfirmed = actionConfirmed; }
}
