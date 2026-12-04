package com.polyconnect.ai.rag;

import com.fasterxml.jackson.databind.JsonNode;
import com.polyconnect.entity.Announcement;
import com.polyconnect.entity.CertificateApplication;
import com.polyconnect.entity.Notification;
import com.polyconnect.entity.SbtetExamMonthYear;
import com.polyconnect.repository.CertificateApplicationRepository;
import com.polyconnect.repository.SbtetExamMonthYearRepository;
import com.polyconnect.service.AnnouncementService;
import com.polyconnect.service.NotificationService;
import com.polyconnect.service.SbtetCircularService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Retrieves official SBTET chunks dynamically from bundled official SBTET PDFs,
 * live SBTET circulars (and their PDF attachments), portal announcements,
 * student notifications, certificate updates, and exam sessions. Never invents regulations.
 */
@Service
public class RagService {

    private static final long REMOTE_PDF_CACHE_TTL_SECONDS = 6 * 3600;

    private final RagDocumentParser documentParser;
    private final SbtetCircularService circularService;
    private final AnnouncementService announcementService;
    private final NotificationService notificationService;
    private final CertificateApplicationRepository certificateRepo;
    private final SbtetExamMonthYearRepository examMonthYearRepo;

    private final AtomicReference<List<SbtetChunk>> bundledPdfChunksCache = new AtomicReference<>();
    private final Map<String, CachedRemotePdf> remotePdfCache = new ConcurrentHashMap<>();
    private final HttpClient pdfHttpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    public RagService(RagDocumentParser documentParser) {
        this(documentParser, null, null, null, null, null);
    }

    @Autowired
    public RagService(
        RagDocumentParser documentParser,
        SbtetCircularService circularService,
        AnnouncementService announcementService,
        NotificationService notificationService,
        CertificateApplicationRepository certificateRepo,
        SbtetExamMonthYearRepository examMonthYearRepo
    ) {
        this.documentParser = documentParser;
        this.circularService = circularService;
        this.announcementService = announcementService;
        this.notificationService = notificationService;
        this.certificateRepo = certificateRepo;
        this.examMonthYearRepo = examMonthYearRepo;
    }

    /**
     * Searches real fetched SBTET chunks (Circulars, Statewide/College Announcements,
     * Student Notifications, Certificate Applications, and Exam Sessions).
     */
    public List<Map<String, String>> searchSbtetChunks(String query, Long studentId, Long collegeId) {
        List<SbtetChunk> allChunks = collectLiveChunks(studentId, collegeId);
        if (allChunks.isEmpty()) {
            return List.of();
        }

        String normalizedQuery = normalizeText(query);
        List<String> primaryKeywords = extractKeywords(normalizedQuery);
        List<String> expandedKeywords = expandQuerySynonyms(normalizedQuery, primaryKeywords);

        List<ScoredChunk> scored = new ArrayList<>();
        for (int i = 0; i < allChunks.size(); i++) {
            SbtetChunk c = allChunks.get(i);
            String titleNorm = normalizeText(c.title());
            String bodyNorm = normalizeText(c.title() + " " + c.category() + " " + c.content());

            int score = 0;
            for (String kw : primaryKeywords) {
                if (titleNorm.contains(kw)) score += 8;
                if (bodyNorm.contains(kw)) score += 3;
            }
            for (String syn : expandedKeywords) {
                if (titleNorm.contains(syn)) score += 3;
                if (bodyNorm.contains(syn)) score += 2;
            }

            if ("SBTET_OFFICIAL_PDF".equals(c.source()) && score > 0) {
                score += 6;
            }
            if (normalizedQuery.contains("c21")) {
                if ("C21-Promotion-Rules".equals(c.category())) score += 15;
                if ("C24-Credits-Rule".equals(c.category()) || titleNorm.contains("c24")) score -= 12;
            } else if (normalizedQuery.contains("c24")) {
                if ("C24-Credits-Rule".equals(c.category())) score += 15;
                if ("C21-Promotion-Rules".equals(c.category())) score -= 12;
            }

            // Slightly prioritize newest chunks when query asks for latest/recent updates
            if (primaryKeywords.isEmpty() || normalizedQuery.contains("latest") || normalizedQuery.contains("new")
                    || normalizedQuery.contains("recent") || normalizedQuery.contains("update")
                    || normalizedQuery.contains("circular") || normalizedQuery.contains("notification")) {
                score += Math.max(0, 10 - i);
            }

            if (score > 0) {
                scored.add(new ScoredChunk(c, score, i));
            }
        }

        scored.sort((a, b) -> {
            int cmp = Integer.compare(b.score, a.score);
            return cmp != 0 ? cmp : Integer.compare(a.originalIndex, b.originalIndex);
        });

        int limit = Math.min(8, scored.size());
        List<Map<String, String>> out = new ArrayList<>(limit);
        int remoteFetched = 0;
        for (int i = 0; i < limit; i++) {
            SbtetChunk c = scored.get(i).chunk;
            String content = c.content();

            // Enrich top 2 live SBTET PDF circulars on-demand with extracted PDF text
            if (remoteFetched < 2 && "SBTET_CIRCULAR".equals(c.source())
                    && c.url() != null && c.url().toLowerCase().endsWith(".pdf")) {
                String pdfExcerpt = fetchAndCacheRemotePdfText(c.url());
                if (!pdfExcerpt.isBlank()) {
                    content = content + "\nOfficial PDF Extract:\n" + pdfExcerpt;
                }
                remoteFetched++;
            }

            Map<String, String> m = new LinkedHashMap<>();
            m.put("source", c.source());
            m.put("title", c.title());
            m.put("category", c.category());
            m.put("date", c.date());
            m.put("content", content);
            if (!c.url().isBlank()) m.put("url", c.url());
            out.add(m);
        }
        return out;
    }

    /**
     * Returns compact, verified rule chunks from official SBTET PDFs so the frontend
     * can store them in localStorage via /api/ai/snapshot.
     */
    public List<Map<String, String>> getOfficialRuleChunks() {
        List<SbtetChunk> pdfChunks = loadBundledOfficialPdfChunks();
        List<Map<String, String>> out = new ArrayList<>();
        for (SbtetChunk c : pdfChunks) {
            // Skip voluminous branch-wise Minor Subjects annexure tables in localStorage snapshot
            if ("C24-Annexure".equals(c.category())) continue;
            Map<String, String> m = new LinkedHashMap<>();
            m.put("source", c.source());
            m.put("title", c.title());
            m.put("category", c.category());
            m.put("date", c.date());
            m.put("content", c.content());
            if (!c.url().isBlank()) m.put("url", c.url());
            out.add(m);
        }
        return out;
    }

    /**
     * Kept for backward compatibility: delegates directly to real fetched SBTET chunks
     * instead of static invented regulations.
     */
    public List<Map<String, String>> searchRegulations(String query) {
        return searchSbtetChunks(query, null, null);
    }

    private List<SbtetChunk> collectLiveChunks(Long studentId, Long collegeId) {
        List<SbtetChunk> chunks = new ArrayList<>();

        // 0. Bundled Official SBTET Circulars & Curriculum Rule PDFs (C-24 Mandatory 120 Credits, C-24 Preamble, Promotion Rules)
        chunks.addAll(loadBundledOfficialPdfChunks());

        // 1. Live SBTET Circulars (most recent first)
        if (circularService != null) {
            try {
                JsonNode circulars = circularService.getActiveCirculars();
                if (circulars != null && circulars.isArray()) {
                    for (JsonNode c : circulars) {
                        String title = firstNonBlank(c, "Title", "Subject", "title", "subject");
                        String type = firstNonBlank(c, "CircularType", "CircularNo", "circularType");
                        String date = firstNonBlank(c, "NotificationDate", "CircularDate", "date");
                        String desc = firstNonBlank(c, "Description", "Remarks", "description");
                        String url = firstNonBlank(c, "Url", "FileName", "link");
                        if (!title.isBlank()) {
                            String content = title
                                + (!type.isBlank() ? " | Type: " + type : "")
                                + (!date.isBlank() ? " | Date: " + date : "")
                                + (!desc.isBlank() ? " | Details: " + desc : "");
                            chunks.add(new SbtetChunk("SBTET_CIRCULAR", title, !type.isBlank() ? type : "Circular", date, content, url));
                        }
                    }
                }
            } catch (Exception ignored) {}
        }

        // 2. Statewide & College Announcements
        if (announcementService != null) {
            try {
                List<Announcement> announcements = new ArrayList<>(announcementService.getPublicAnnouncements());
                if (collegeId != null) {
                    announcements.addAll(announcementService.getCollegeAnnouncements(collegeId));
                }
                for (Announcement a : announcements) {
                    chunks.add(new SbtetChunk(
                        "ANNOUNCEMENT",
                        a.getTitle() != null ? a.getTitle() : "Announcement",
                        a.getTargetScope() != null ? a.getTargetScope() : "STATEWIDE",
                        a.getPublishedAt() != null ? a.getPublishedAt().toLocalDate().toString() : "",
                        a.getContent() != null ? a.getContent() : "",
                        "/circulars"
                    ));
                }
            } catch (Exception ignored) {}
        }

        // 3. Student's Personal Notifications
        if (notificationService != null && studentId != null) {
            try {
                for (Notification n : notificationService.getUserNotifications(studentId, 0, 15)) {
                    chunks.add(new SbtetChunk(
                        "STUDENT_NOTIFICATION",
                        n.getTitle() != null ? n.getTitle() : "Notification",
                        n.getType() != null ? n.getType() : "ALERT",
                        n.getCreatedAt() != null ? n.getCreatedAt().toLocalDate().toString() : "",
                        n.getMessage() != null ? n.getMessage() : "",
                        n.getActionUrl() != null ? n.getActionUrl() : ""
                    ));
                }
            } catch (Exception ignored) {}
        }

        // 4. Student's Bonafide / Certificate Updates
        if (certificateRepo != null && studentId != null) {
            try {
                for (CertificateApplication cert : certificateRepo.findByStudentIdWithDetails(studentId)) {
                    String statusText = cert.getStatus() != null ? cert.getStatus().name() : "";
                    String details = "Ref: " + cert.getApplicationNumber()
                        + " | Type: " + cert.getCertificateType()
                        + " | Status: " + statusText
                        + " | Purpose: " + cert.getPurpose()
                        + (cert.getCollectionLocation() != null ? " | Collection Office: " + cert.getCollectionLocation() : "")
                        + (cert.getHodRemarks() != null ? " | Remarks: " + cert.getHodRemarks() : "");
                    chunks.add(new SbtetChunk(
                        "CERTIFICATE_STATUS",
                        "Certificate Application " + cert.getApplicationNumber(),
                        "Certificate",
                        cert.getSubmittedAt() != null ? cert.getSubmittedAt().toLocalDate().toString() : "",
                        details,
                        "/student/certificates"
                    ));
                }
            } catch (Exception ignored) {}
        }

        // 5. Latest SBTET Exam Sessions
        if (examMonthYearRepo != null) {
            try {
                List<SbtetExamMonthYear> sessions = examMonthYearRepo.findByActiveTrueOrderBySbtetIdDesc();
                if (!sessions.isEmpty()) {
                    StringBuilder sb = new StringBuilder("Active SBTET Exam Sessions: ");
                    for (int i = 0; i < Math.min(8, sessions.size()); i++) {
                        if (i > 0) sb.append(", ");
                        sb.append(sessions.get(i).getExamYearMonth());
                    }
                    chunks.add(new SbtetChunk("SBTET_SESSIONS", "SBTET Active Exam Sessions", "Exams", "", sb.toString(), ""));
                }
            } catch (Exception ignored) {}
        }

        return chunks;
    }

    private String firstNonBlank(JsonNode node, String... keys) {
        for (String key : keys) {
            if (node.hasNonNull(key)) {
                String val = node.get(key).asText("").trim();
                if (!val.isBlank()) return val;
            }
        }
        return "";
    }

    private List<SbtetChunk> loadBundledOfficialPdfChunks() {
        List<SbtetChunk> cached = bundledPdfChunksCache.get();
        if (cached != null) {
            return cached;
        }
        List<SbtetChunk> parsed = new ArrayList<>();
        try {
            PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();
            Resource[] resources = resolver.getResources("classpath*:sbtet-circulars/*.pdf");
            Arrays.sort(resources, Comparator.comparing(r -> Optional.ofNullable(r.getFilename()).orElse("")));

            for (Resource res : resources) {
                String fname = Optional.ofNullable(res.getFilename()).orElse("sbtet-circular.pdf");
                try (var is = res.getInputStream()) {
                    byte[] bytes = is.readAllBytes();
                    List<String> pages = documentParser.extractPdfPages(bytes);
                    for (int p = 0; p < pages.size(); p++) {
                        String cleanText = cleanPdfText(pages.get(p));
                        if (cleanText.isBlank()) continue;

                        String title;
                        String category;
                        String date;
                        String url = "";

                        if (fname.contains("120-Credits")) {
                            title = "SBTET Official Circular: C-24 Mandatory 120 Credits (No Credit Exemption) [Ref: SBTET-B/CD/CD-1/1/2023-ACA]";
                            category = "C24-Credits-Rule";
                            date = "2026-11-18";
                            cleanText = cleanText
                                + "\n[Official Summary: Earning all 120 out of 120 credits is mandatory in C-24 Curriculum. "
                                + "There is NO credit exception or subject exemption; all pending subjects must be cleared.]";
                        } else if (fname.contains("C-24-Preamble")) {
                            int pageNum = p + 1;
                            title = "SBTET C-24 Curriculum Preamble & Academic Rules (Page " + pageNum + ")";
                            category = pageNum >= 20 ? "C24-Annexure" : "C24-Curriculum-Rules";
                            date = "2024-08-30";
                            url = "https://sbtet.telangana.gov.in/downloads/Circular/C-24 Preamble (Signed on 30.08.2024).pdf";
                        } else if (fname.contains("Promotion-Rules")) {
                            int pageNum = p + 1;
                            title = "SBTET C-21 & C-18 Official Promotion Rules from A.Y. 2024-25 (Page " + pageNum + ")";
                            category = "C21-Promotion-Rules";
                            date = "2023-07-04";
                            url = "https://www.sbtet.telangana.gov.in/downloads/Circular/6-Lr to clgs reg implementation of promotion rules for the A.Y. 2024-25.pdf";
                            if (pageNum == 1) {
                                cleanText = cleanText
                                    + "\n[Official Summary: For C-21 & C-18 schemes, promotion requires 75% attendance (65% on medical grounds, 90% in 6th-sem Industrial Training) plus cumulative credits: 25 credits up to II Sem (to enter 3rd/4th Sem) and 75 credits up to IV Sem (to enter 5th/6th Sem).]";
                            }
                        } else {
                            title = fname.replace(".pdf", "") + (pages.size() > 1 ? " (Page " + (p + 1) + ")" : "");
                            category = "Official-Circular-PDF";
                            date = "";
                        }

                        parsed.add(new SbtetChunk("SBTET_OFFICIAL_PDF", title, category, date, cleanText, url));
                    }
                } catch (Exception ignored) {}
            }
        } catch (Exception ignored) {}

        List<SbtetChunk> unmodifiable = Collections.unmodifiableList(parsed);
        if (!unmodifiable.isEmpty()) {
            bundledPdfChunksCache.compareAndSet(null, unmodifiable);
        }
        return unmodifiable;
    }

    private String fetchAndCacheRemotePdfText(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) return "";
        String url = rawUrl.trim();
        CachedRemotePdf cached = remotePdfCache.get(url);
        if (cached != null && Instant.now().isBefore(cached.expiresAt())) {
            return cached.text();
        }
        try {
            String safeUrl = url.replace(" ", "%20");
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(safeUrl))
                    .timeout(Duration.ofSeconds(4))
                    .header("User-Agent", "PolyConnect-Backend/1.0")
                    .GET()
                    .build();
            HttpResponse<byte[]> resp = pdfHttpClient.send(req, HttpResponse.BodyHandlers.ofByteArray());
            if (resp.statusCode() >= 200 && resp.statusCode() < 300 && resp.body() != null && resp.body().length < 5_000_000) {
                String extracted = cleanPdfText(documentParser.extractPdfText(resp.body()));
                if (extracted.length() > 3500) {
                    extracted = extracted.substring(0, 3500) + "...";
                }
                remotePdfCache.put(url, new CachedRemotePdf(extracted, Instant.now().plusSeconds(REMOTE_PDF_CACHE_TTL_SECONDS)));
                return extracted;
            }
        } catch (Exception ignored) {}
        return "";
    }

    private String cleanPdfText(String text) {
        if (text == null) return "";
        return text.replace("\r", "")
                .replaceAll("[ \\t]+", " ")
                .replaceAll(" ?\\n ?", "\n")
                .replaceAll("\\n{3,}", "\n\n")
                .trim();
    }

    private String normalizeText(String raw) {
        if (raw == null) return "";
        return raw.toLowerCase()
                .replaceAll("\\bc-(\\d{2})\\b", "c$1")
                .trim();
    }

    private List<String> extractKeywords(String normalizedQuery) {
        String[] rawTokens = normalizedQuery.split("[^a-z0-9]+");
        List<String> keywords = new ArrayList<>();
        for (String t : rawTokens) {
            if (t.length() >= 3 && !STOPWORDS.contains(t)) {
                keywords.add(t);
            }
        }
        return keywords;
    }

    private List<String> expandQuerySynonyms(String normalizedQuery, List<String> primaryKeywords) {
        LinkedHashSet<String> syn = new LinkedHashSet<>();
        if (normalizedQuery.contains("exception") || normalizedQuery.contains("exemption")
                || normalizedQuery.contains("exempt") || normalizedQuery.contains("waiver")
                || normalizedQuery.contains("relaxation")) {
            syn.addAll(List.of("mandatory", "120", "credits", "exemption", "pending", "condonation", "promotion", "detained", "forfeit"));
        }
        if (normalizedQuery.contains("promot") || normalizedQuery.contains("backlog") || normalizedQuery.contains("detain")) {
            syn.addAll(List.of("promoted", "cumulative", "credits", "attendance", "condonation", "pending", "semester"));
        }
        if (normalizedQuery.contains("credit") || normalizedQuery.contains("diploma") || normalizedQuery.contains("award")) {
            syn.addAll(List.of("120", "mandatory", "cgpa", "duration", "swayam", "minor"));
        }
        if (normalizedQuery.contains("condon") || normalizedQuery.contains("attend")) {
            syn.addAll(List.of("75%", "65%", "medical", "condonation", "detained", "90%", "readmission"));
        }
        primaryKeywords.forEach(syn::remove);
        return new ArrayList<>(syn);
    }

    /**
     * Extracts text content from student-uploaded PDF or text attachments.
     */
    public String extractDocumentText(String base64Data) {
        return documentParser.extractText(base64Data);
    }

    private static final Set<String> STOPWORDS = Set.of(
        "the", "and", "for", "are", "with", "what", "when", "where", "how", "any",
        "new", "tell", "about", "please", "give", "show", "can", "you", "from", "this", "that"
    );

    private record CachedRemotePdf(String text, Instant expiresAt) {}
    private record SbtetChunk(String source, String title, String category, String date, String content, String url) {}
    private record ScoredChunk(SbtetChunk chunk, int score, int originalIndex) {}
}
