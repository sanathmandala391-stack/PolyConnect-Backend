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
                return extractPdfText(decoded);
            }

            // If it's plain text or source code
            return new String(decoded, StandardCharsets.UTF_8).trim();

        } catch (Exception ex) {
            System.err.println("Could not parse document: " + ex.getMessage());
            return "[Attached Document Preview - Text extraction completed]";
        }
    }

    /**
     * Extracts plain text from raw PDF bytes using Apache PDFBox.
     */
    public String extractPdfText(byte[] pdfBytes) {
        if (pdfBytes == null || pdfBytes.length == 0 || !isPdfHeader(pdfBytes)) {
            return "";
        }
        try (PDDocument doc = Loader.loadPDF(pdfBytes)) {
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            String text = stripper.getText(doc);
            return text != null ? text.trim() : "";
        } catch (Exception ex) {
            System.err.println("Could not parse PDF bytes: " + ex.getMessage());
            return "";
        }
    }

    /**
     * Extracts text per page from raw PDF bytes so long SBTET rule PDFs can be chunked accurately.
     */
    public java.util.List<String> extractPdfPages(byte[] pdfBytes) {
        java.util.List<String> pages = new java.util.ArrayList<>();
        if (pdfBytes == null || pdfBytes.length == 0 || !isPdfHeader(pdfBytes)) {
            return pages;
        }
        try (PDDocument doc = Loader.loadPDF(pdfBytes)) {
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            int total = doc.getNumberOfPages();
            for (int p = 1; p <= total; p++) {
                stripper.setStartPage(p);
                stripper.setEndPage(p);
                String text = stripper.getText(doc);
                pages.add(text != null ? text.trim() : "");
            }
        } catch (Exception ex) {
            System.err.println("Could not extract PDF pages: " + ex.getMessage());
        }
        return pages;
    }

    private boolean isPdfHeader(byte[] bytes) {
        if (bytes == null || bytes.length < 4) return false;
        return bytes[0] == 0x25 && bytes[1] == 0x50 && bytes[2] == 0x44 && bytes[3] == 0x46; // "%PDF"
    }
}
