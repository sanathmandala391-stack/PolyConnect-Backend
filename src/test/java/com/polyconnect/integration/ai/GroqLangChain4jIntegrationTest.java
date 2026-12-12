package com.polyconnect.integration.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.polyconnect.ai.agent.UniversalStudentAgent;
import com.polyconnect.ai.rag.RagDocumentParser;
import com.polyconnect.ai.rag.RagService;
import com.polyconnect.ai.tools.*;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.model.chat.ChatLanguageModel;
import dev.langchain4j.model.output.Response;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class GroqLangChain4jIntegrationTest {

    @Test
    void groqFactoryAppliesDefaultsCachesModelsAndCleansThinkTags() {
        GroqChatModelFactory factory = new GroqChatModelFactory("test-groq-key", "", "");
        assertTrue(factory.isConfigured());
        assertEquals(GroqChatModelFactory.DEFAULT_BASE_URL, factory.getBaseUrl());
        assertEquals(GroqChatModelFactory.DEFAULT_MODEL, factory.getModelName());

        ChatLanguageModel first = factory.getModel(0.2, 2048);
        ChatLanguageModel second = factory.getModel(0.2, 2048);
        ChatLanguageModel different = factory.getModel(0.15, 1024);

        assertNotNull(first);
        assertSame(first, second);
        assertNotSame(first, different);

        assertEquals("Final concise answer.", factory.cleanReplyText("<think>internal reasoning</think>\nFinal concise answer.  "));
    }

    @Test
    void groqFactoryRejectsMissingApiKeyWhenCallingGetModel() {
        GroqChatModelFactory unconfigured = new GroqChatModelFactory("   ", null, null);
        assertEquals(GroqChatModelFactory.DEFAULT_BASE_URL, unconfigured.getBaseUrl());
        assertEquals(GroqChatModelFactory.DEFAULT_MODEL, unconfigured.getModelName());
        if (System.getenv("GROQ_API_KEY") == null || System.getenv("GROQ_API_KEY").isBlank()) {
            assertFalse(unconfigured.isConfigured());
            assertThrows(IllegalStateException.class, () -> unconfigured.getModel(0.2, 1024));
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void universalStudentAgentExecutesToolCallLoopThroughLangChain4j() {
        AttendanceTools attendanceTools = mock(AttendanceTools.class);
        ResultTools resultTools = mock(ResultTools.class);
        HallTicketTools hallTicketTools = mock(HallTicketTools.class);
        FeeTools feeTools = mock(FeeTools.class);
        NotificationTools notificationTools = mock(NotificationTools.class);
        StudentProfileTools profileTools = mock(StudentProfileTools.class);
        AcademicTools academicTools = mock(AcademicTools.class);
        StudentActionTools actionTools = mock(StudentActionTools.class);
        RagService ragService = mock(RagService.class);
        GroqChatModelFactory groqFactory = mock(GroqChatModelFactory.class);
        ChatLanguageModel chatModel = mock(ChatLanguageModel.class);

        when(groqFactory.isConfigured()).thenReturn(true);
        when(groqFactory.getModelName()).thenReturn("openai/gpt-oss-120b");
        when(groqFactory.getModel(anyDouble(), anyInt())).thenReturn(chatModel);
        when(groqFactory.cleanReplyText(anyString())).thenAnswer(inv -> inv.getArgument(0, String.class).trim());

        when(actionTools.requestHodMeeting("Lab project review"))
                .thenReturn(Map.of("status", "SUBMITTED", "message", "Meeting request filed."));

        ToolExecutionRequest toolReq = ToolExecutionRequest.builder()
                .id("call_123")
                .name("requestHodMeeting")
                .arguments("{\"reason\":\"Lab project review\"}")
                .build();

        when(chatModel.generate(anyList(), anyList()))
                .thenReturn(
                        Response.from(AiMessage.from(toolReq)),
                        Response.from(AiMessage.from("Your meeting request with the Department HOD has been submitted."))
                );

        UniversalStudentAgent agent = new UniversalStudentAgent(
                attendanceTools, resultTools, hallTicketTools, feeTools,
                notificationTools, profileTools, academicTools, actionTools,
                ragService, groqFactory, new ObjectMapper()
        );

        UniversalStudentAgent.AgentResponse response = agent.execute(
                "Please book a meeting with my HOD for Lab project review",
                List.of(Map.of("role", "user", "content", "Hello"), Map.of("role", "assistant", "content", "Hi!"))
        );

        assertEquals("Your meeting request with the Department HOD has been submitted.", response.replyText());
        assertEquals(List.of("requestHodMeeting"), response.toolsInvoked());
        verify(actionTools, times(1)).requestHodMeeting("Lab project review");

        ArgumentCaptor<List<ChatMessage>> msgsCaptor = ArgumentCaptor.forClass(List.class);
        ArgumentCaptor<List<ToolSpecification>> specsCaptor = ArgumentCaptor.forClass(List.class);
        verify(chatModel, times(2)).generate(msgsCaptor.capture(), specsCaptor.capture());
        assertEquals(14, specsCaptor.getAllValues().get(0).size());
        assertTrue(msgsCaptor.getAllValues().get(1).stream().anyMatch(m -> m instanceof ToolExecutionResultMessage));
    }

    @Test
    @SuppressWarnings("unchecked")
    void universalStudentAgentAnswersPrefetchedQueriesInSingleRoundTrip() {
        AttendanceTools attendanceTools = mock(AttendanceTools.class);
        when(attendanceTools.getMyAttendance()).thenReturn(Map.of("currentStandingPercentage", 81.2));
        when(attendanceTools.calculateAttendanceTarget(75)).thenReturn(Map.of("statusSummary", "81.20%"));

        GroqChatModelFactory groqFactory = mock(GroqChatModelFactory.class);
        ChatLanguageModel chatModel = mock(ChatLanguageModel.class);
        when(groqFactory.isConfigured()).thenReturn(true);
        when(groqFactory.getModel(anyDouble(), anyInt())).thenReturn(chatModel);
        when(groqFactory.cleanReplyText(anyString())).thenAnswer(inv -> inv.getArgument(0, String.class).trim());
        when(chatModel.generate(anyList())).thenReturn(Response.from(AiMessage.from("<think>ok</think>Your attendance is 81.2%.")));
        when(groqFactory.cleanReplyText("<think>ok</think>Your attendance is 81.2%.")).thenReturn("Your attendance is 81.2%.");

        UniversalStudentAgent agent = new UniversalStudentAgent(
                attendanceTools, mock(ResultTools.class), mock(HallTicketTools.class), mock(FeeTools.class),
                mock(NotificationTools.class), mock(StudentProfileTools.class), mock(AcademicTools.class),
                mock(StudentActionTools.class), mock(RagService.class), groqFactory, new ObjectMapper()
        );

        UniversalStudentAgent.AgentResponse res = agent.execute("What is my attendance?", List.of());
        assertEquals("Your attendance is 81.2%.", res.replyText());
        assertTrue(res.toolsInvoked().contains("getMyAttendance"));
        verify(chatModel, never()).generate(anyList(), anyList());
    }

    @Test
    @SuppressWarnings("unchecked")
    void aiDoubtSolverClientHandlesTextImagesAndCircularSummaries() {
        GroqChatModelFactory groqFactory = mock(GroqChatModelFactory.class);
        ChatLanguageModel chatModel = mock(ChatLanguageModel.class);
        when(groqFactory.isConfigured()).thenReturn(true);
        when(groqFactory.getModel(anyDouble(), anyInt())).thenReturn(chatModel);
        when(groqFactory.cleanReplyText(anyString())).thenAnswer(inv -> inv.getArgument(0, String.class).trim());
        when(chatModel.generate(anyList())).thenReturn(Response.from(AiMessage.from("Ohm's law: V = I * R.")));

        AiDoubtSolverClient client = new AiDoubtSolverClient(groqFactory, new RagDocumentParser());

        String textAttachment = "data:text/plain;base64,"
                + Base64.getEncoder().encodeToString("R = 10 ohm, I = 2 A".getBytes(StandardCharsets.UTF_8));
        String answer = client.solveDoubt("EC301", "Basic Electronics", "Ohm's Law", "Find voltage", textAttachment);
        assertEquals("Ohm's law: V = I * R.", answer);

        // Verify image attachments do not crash text-only Groq model calls
        String imageAnswer = client.solveDoubt("EC301", "Basic Electronics", "Ohm's Law", "Find voltage", "data:image/png;base64,AAAA");
        assertEquals("Ohm's law: V = I * R.", imageAnswer);

        ArgumentCaptor<List<ChatMessage>> captor = ArgumentCaptor.forClass(List.class);
        verify(chatModel, times(2)).generate(captor.capture());
        String firstUserPrompt = captor.getAllValues().get(0).get(1).toString();
        assertTrue(firstUserPrompt.contains("R = 10 ohm, I = 2 A"));
        String secondUserPrompt = captor.getAllValues().get(1).get(1).toString();
        assertTrue(secondUserPrompt.contains("attached an image"));

        when(chatModel.generate(anyList())).thenReturn(Response.from(AiMessage.from("- Fee due: 22-12-2026")));
        String summary = client.summarizeCircular("Exam Fee Circular", "Academic", "Last date is 22-12-2026.");
        assertEquals("- Fee due: 22-12-2026", summary);
    }
}
