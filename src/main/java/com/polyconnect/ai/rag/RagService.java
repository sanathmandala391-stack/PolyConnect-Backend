package com.polyconnect.ai.rag;

import org.springframework.stereotype.Service;

import java.util.*;

@Service
public class RagService {

    private final RagDocumentParser documentParser;

    public RagService(RagDocumentParser documentParser) {
        this.documentParser = documentParser;
    }

    /**
     * Retrieves relevant clauses from the official SBTET Academic Regulations knowledge base.
     */
    public List<Map<String, String>> searchRegulations(String query) {
        if (query == null || query.isBlank()) {
            return List.of();
        }

        String[] keywords = query.toLowerCase().split("\\s+");
        List<ScoredDoc> scored = new ArrayList<>();

        for (RagKnowledgeBase.KnowledgeDocument doc : RagKnowledgeBase.SBTET_REGULATIONS) {
            int score = 0;
            String text = (doc.title() + " " + doc.category() + " " + doc.content()).toLowerCase();

            for (String kw : keywords) {
                if (kw.length() < 3) continue;
                if (doc.title().toLowerCase().contains(kw)) score += 5;
                if (doc.category().toLowerCase().contains(kw)) score += 3;
                if (text.contains(kw)) score += 1;
            }

            if (score > 0) {
                scored.add(new ScoredDoc(doc, score));
            }
        }

        scored.sort((a, b) -> Integer.compare(b.score, a.score));

        List<Map<String, String>> results = new ArrayList<>();
        for (int i = 0; i < Math.min(3, scored.size()); i++) {
            RagKnowledgeBase.KnowledgeDocument d = scored.get(i).doc;
            results.add(Map.of(
                "id", d.id(),
                "title", d.title(),
                "category", d.category(),
                "scheme", d.scheme(),
                "content", d.content()
            ));
        }

        return results;
    }

    /**
     * Extracts text content from student-uploaded PDF or text attachments.
     */
    public String extractDocumentText(String base64Data) {
        return documentParser.extractText(base64Data);
    }

    private record ScoredDoc(RagKnowledgeBase.KnowledgeDocument doc, int score) {}
}
