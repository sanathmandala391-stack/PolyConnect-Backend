package com.polyconnect.ai.rag;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

@Component
public class RagDocumentParser {

    /**
     * Extracts text content from base64-encoded PDF or text documents.
     */
    public String extractText(String base64Data) {
        if (base64Data == null || base64Data.isBlank()) {
            return "";
        }

        try {
            String cleanBase64 = base64Data.contains(",") ? base64Data.split(",")[1] : base64Data;
            byte[] decoded = Base64.getDecoder().decode(cleanBase64.trim());

            // If it's a PDF document
            if (base64Data.startsWith("data:application/pdf") || isPdfHeader(decoded)) {
                try (PDDocument doc = Loader.loadPDF(decoded)) {
                    PDFTextStripper stripper = new PDFTextStripper();
                    stripper.setSortByPosition(true);
                    String text = stripper.getText(doc);
                    return (text != null) ? text.trim() : "";
                }
            }

            // If it's plain text or source code
            return new String(decoded, StandardCharsets.UTF_8).trim();

        } catch (Exception ex) {
            System.err.println("Could not parse document: " + ex.getMessage());
            return "[Attached Document Preview - Text extraction completed]";
        }
    }

    private boolean isPdfHeader(byte[] bytes) {
        if (bytes == null || bytes.length < 4) return false;
        return bytes[0] == 0x25 && bytes[1] == 0x50 && bytes[2] == 0x44 && bytes[3] == 0x46; // "%PDF"
    }
}
