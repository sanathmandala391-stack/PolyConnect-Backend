package com.polyconnect.ai.rag;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class RagServicePdfChunkTest {

    @Test
    void bundledOfficialSbtetPdfsAnswerC24ExceptionAndCondonation() {
        RagService ragService = new RagService(new RagDocumentParser());

        List<Map<String, String>> exceptionChunks = ragService.searchSbtetChunks("c24 exception", null, null);
        assertFalse(exceptionChunks.isEmpty(), "Expected bundled SBTET PDF chunks for 'c24 exception'");

        Map<String, String> top = exceptionChunks.get(0);
        assertTrue(top.get("title").contains("120 Credits"), "Expected 120-credit circular first, got: " + top.get("title"));
        assertTrue(top.get("content").contains("120 credits"), "Expected 120 credits rule in circular content");
        assertEquals("2026-11-18", top.get("date"));

        List<Map<String, String>> condonationChunks = ragService.searchSbtetChunks("c24 attendance condonation", null, null);
        assertFalse(condonationChunks.isEmpty(), "Expected C-24 Preamble chunks for attendance condonation");
        boolean found75Rule = condonationChunks.stream()
                .anyMatch(c -> c.get("content").contains("75%") && c.get("content").contains("65%"));
        assertTrue(found75Rule, "Expected 75%/65% medical condonation rule from C-24 Preamble");

        List<Map<String, String>> snapshotChunks = ragService.getOfficialRuleChunks();
        assertTrue(snapshotChunks.size() >= 15, "Expected official rule chunks for snapshot localStorage cache");
    }
}
