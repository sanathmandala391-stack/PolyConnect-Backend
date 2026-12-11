package com.polyconnect.controller;

import com.polyconnect.entity.FeedbackEntry;
import com.polyconnect.repository.FeedbackEntryRepository;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class FeedbackControllerTest {

    @Test
    void storesFeedbackInDatabaseWithoutSendingAnyEmail() {
        FeedbackEntryRepository repo = mock(FeedbackEntryRepository.class);
        when(repo.save(any(FeedbackEntry.class))).thenAnswer(inv -> {
            FeedbackEntry e = inv.getArgument(0);
            e.setId(15L);
            return e;
        });

        FeedbackController controller = new FeedbackController(repo);
        var req = new FeedbackController.FeedbackSubmitRequest(
                "  Sanath Kumar  ",
                "sanath@example.com",
                "9876543210",
                "Very helpful portal"
        );

        var res = controller.submitFeedback(req, null);
        assertEquals(200, res.getStatusCode().value());
        Map<String, Object> body = res.getBody();
        assertNotNull(body);
        assertEquals(true, body.get("success"));
        assertEquals(15L, body.get("id"));
        verify(repo, times(1)).save(any(FeedbackEntry.class));
    }

    @Test
    void rejectsBlankFeedbackFields() {
        FeedbackEntryRepository repo = mock(FeedbackEntryRepository.class);
        FeedbackController controller = new FeedbackController(repo);

        assertThrows(
                IllegalArgumentException.class,
                () -> controller.submitFeedback(
                        new FeedbackController.FeedbackSubmitRequest("", "a@b.com", "9999999999", "Hi"),
                        null
                )
        );
        verify(repo, never()).save(any());
    }
}
