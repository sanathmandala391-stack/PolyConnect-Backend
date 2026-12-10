package com.polyconnect.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.polyconnect.entity.CareerOpportunity;
import com.polyconnect.entity.Student;
import com.polyconnect.repository.CareerOpportunityRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Career Hub Service for Final-Year (5th & 6th Semester) Polytechnic Students.
 * Combines live external tech/engineering job feed refresh with branch-specific
 * Diploma apprenticeships, internships, and official placement drives with posters.
 */
@Service
public class CareerHubService {

    private static final Logger log = LoggerFactory.getLogger(CareerHubService.class);
    private static final Pattern SEM_NUMBER_PATTERN = Pattern.compile("(\\d+)");

    private final CareerOpportunityRepository repository;
    private final RestClient liveFeedClient;

    public CareerHubService(CareerOpportunityRepository repository) {
        this.repository = repository;
        SimpleClientHttpRequestFactory rf = new SimpleClientHttpRequestFactory();
        rf.setConnectTimeout(6000);
        rf.setReadTimeout(10000);
        this.liveFeedClient = RestClient.builder()
                .requestFactory(rf)
                .defaultHeader("User-Agent", "PolyConnect-CareerHub/1.0")
                .build();
    }

    public boolean isFinalYearSemester(String semesterStr) {
        if (semesterStr == null || semesterStr.isBlank()) return false;
        String upper = semesterStr.trim().toUpperCase(Locale.ROOT);
        if (upper.equals("V") || upper.equals("VI") || upper.contains("5TH") || upper.contains("6TH")) {
            return true;
        }
        Matcher m = SEM_NUMBER_PATTERN.matcher(upper);
        if (m.find()) {
            try {
                int num = Integer.parseInt(m.group(1));
                return num == 5 || num == 6;
            } catch (NumberFormatException ignored) {
                return false;
            }
        }
        return false;
    }

    public Map<String, Object> getCareerHubForStudent(Student student) {
        String sem = student.getCurrentSemester();
        String branchCode = student.getBranch() != null && student.getBranch().getCode() != null
                ? student.getBranch().getCode().trim().toUpperCase(Locale.ROOT)
                : "ALL";
        String branchName = student.getBranch() != null && student.getBranch().getName() != null
                ? student.getBranch().getName()
                : branchCode;

        boolean eligible = isFinalYearSemester(sem);
        if (!eligible) {
            return Map.of(
                    "eligible", false,
                    "currentSemester", sem != null ? sem : "N/A",
                    "branchCode", branchCode,
                    "branchName", branchName,
                    "message", "Career Hub (Branch Jobs, Internships & Apprenticeships) is unlocked exclusively for Final-Year 5th & 6th Semester Diploma students.",
                    "opportunities", List.of()
            );
        }

        List<CareerOpportunity> allActive = repository.findByActiveTrueOrderByFetchedAtDesc(PageRequest.of(0, 60));
        if (allActive.isEmpty()) {
            refreshLiveAndOfficialOpportunities();
            allActive = repository.findByActiveTrueOrderByFetchedAtDesc(PageRequest.of(0, 60));
        }

        List<CareerOpportunity> matched = allActive.stream()
                .filter(op -> matchesBranch(op.getBranchTags(), branchCode))
                .toList();

        return Map.of(
                "eligible", true,
                "currentSemester", sem,
                "branchCode", branchCode,
                "branchName", branchName,
                "message", "Final-Year Career Hub active for " + branchCode + " (" + sem + "). Showing live & verified opportunities.",
                "opportunities", matched
        );
    }

    @Scheduled(fixedDelay = 3600000L, initialDelay = 55000L)
    public void scheduledFeedRefresh() {
        try {
            refreshLiveAndOfficialOpportunities();
        } catch (Exception ex) {
            log.warn("Career Hub scheduled refresh skipped: {}", ex.getMessage());
        }
    }

    public int refreshLiveAndOfficialOpportunities() {
        int savedCount = 0;

        // 1. Ensure curated verified Indian Diploma Apprenticeships / Internships / Govt Drives exist
        savedCount += upsertOfficialDiplomaEntries();

        // 2. Fetch live entry-level/internship tech & engineering openings from Arbeitnow public API (no auth required)
        try {
            JsonNode root = liveFeedClient.get()
                    .uri("https://www.arbeitnow.com/api/job-board-api")
                    .retrieve()
                    .body(JsonNode.class);

            JsonNode data = root != null ? root.path("data") : null;
            if (data != null && data.isArray()) {
                int addedLive = 0;
                for (JsonNode job : data) {
                    if (addedLive >= 10) break;
                    String title = job.path("title").asText("").trim();
                    String company = job.path("company_name").asText("").trim();
                    String url = job.path("url").asText("").trim();
                    String slug = job.path("slug").asText("").trim();
                    if (title.isBlank() || url.isBlank() || slug.isBlank()) continue;

                    String branchTags = classifyBranchesFromText(title + " " + job.path("description").asText(""));
                    String lowerTitle = title.toLowerCase(Locale.ROOT);
                    String type = lowerTitle.contains("intern") || lowerTitle.contains("werkstudent") || lowerTitle.contains("trainee")
                            ? "INTERNSHIP"
                            : "JOB";

                    // Keep relevant trainee/intern/junior engineering listings for diploma graduates
                    boolean isEntryRelevant = lowerTitle.contains("intern")
                            || lowerTitle.contains("junior")
                            || lowerTitle.contains("trainee")
                            || lowerTitle.contains("technician")
                            || lowerTitle.contains("support")
                            || lowerTitle.contains("developer")
                            || lowerTitle.contains("engineer");
                    if (!isEntryRelevant) continue;

                    String rawDesc = job.path("description").asText("")
                            .replaceAll("<[^>]+>", " ")
                            .replaceAll("\\s+", " ")
                            .trim();
                    String summaryMatter = rawDesc.length() > 360 ? rawDesc.substring(0, 360) + "..." : rawDesc;
                    if (summaryMatter.isBlank()) {
                        summaryMatter = "Live engineering/technical opening fetched from Arbeitnow public feed for final-year diploma candidates.";
                    }

                    CareerOpportunity op = repository.findByExternalId("ARBEIT-" + slug).orElseGet(CareerOpportunity::new);
                    op.setExternalId("ARBEIT-" + slug);
                    op.setTitle(truncate(title, 250));
                    op.setOrganization(truncate(company.isBlank() ? "Employer" : company, 180));
                    op.setOpportunityType(type);
                    op.setBranchTags(branchTags);
                    op.setMinSemester(5);
                    op.setLocation(truncate(job.path("location").asText("Remote / Hybrid"), 150));
                    op.setStipendOrSalary(job.path("remote").asBoolean(false) ? "Remote Eligible" : "Standard Industry Package");
                    op.setSummaryMatter(summaryMatter);
                    op.setPosterUrl("/posters/poster-live-tech.svg");
                    op.setSourceName("Arbeitnow Live Job Feed");
                    op.setApplyUrl(truncate(url, 600));
                    op.setDeadlineDate("Open / Rolling");
                    op.setActive(true);
                    op.setFetchedAt(LocalDateTime.now(ZoneOffset.UTC));
                    repository.save(op);
                    savedCount++;
                    addedLive++;
                }
            }
        } catch (Exception ex) {
            log.debug("Live Arbeitnow job feed unavailable: {}", ex.getMessage());
        }

        return savedCount;
    }

    private int upsertOfficialDiplomaEntries() {
        List<CareerOpportunity> defaults = List.of(
                buildCurated(
                        "NATS-2026-BOAT-SR",
                        "NATS 2.0 Diploma Technician Apprenticeship (Southern Region / Telangana)",
                        "Ministry of Education • BOAT (SR)",
                        "APPRENTICESHIP",
                        "ALL,CS,EC,EE,ME,CE,IT",
                        "Telangana & Southern States",
                        "Rs. 8,000 – Rs. 15,000 / month (Govt. Stipend)",
                        "1-year statutory Apprenticeship training across Central PSUs, State Electricity Boards, DRDO, ECIL, BHEL, and private core industries under the Apprentices Act.",
                        "/posters/poster-nats-apprentice.svg",
                        "Official NATS 2.0 Govt Portal",
                        "https://nats.education.gov.in/",
                        "Rolling Cycle"
                ),
                buildCurated(
                        "AICTE-INTERN-TECH",
                        "AICTE National Internship Portal — Diploma Engineering Internships",
                        "All India Council for Technical Education (AICTE)",
                        "INTERNSHIP",
                        "ALL,CS,EC,EE,ME,CE,IT,AIML",
                        "Hyderabad / Telangana / Remote",
                        "Stipend / Certificate Based",
                        "Verified short-term & industrial-training internships for 5th & 6th semester polytechnic students across software, embedded IoT, CAD/CAM, civil survey, and power systems.",
                        "/posters/poster-aicte-intern.svg",
                        "AICTE Internship Portal",
                        "https://internship.aicte-india.org/",
                        "Open Admissions"
                ),
                buildCurated(
                        "ECIL-BHEL-HYD-DIPLOMA",
                        "ECIL / BHEL Hyderabad — Technician Apprentice & Junior Technical Trainee Track",
                        "Electronics Corporation of India Ltd & BHEL (PSUs)",
                        "APPRENTICESHIP",
                        "EC,EE,ME,CS,ICE,ALL",
                        "Hyderabad, Telangana",
                        "As per PSU / NATS Norms",
                        "Final-year & completing Diploma candidates in ECE, EEE, Mechanical, and CSE branches preparing for ECIL / BHEL Hyderabad technical apprenticeship & junior technician drives.",
                        "/posters/poster-psu-core.svg",
                        "ECIL / BHEL Official Careers",
                        "https://www.ecil.co.in/jobs.html",
                        "Check Notification Window"
                ),
                buildCurated(
                        "TG-TASK-FINAL-SEM",
                        "TASK Telangana — Final-Year Polytechnic Campus Placement & Embedded/IT Drives",
                        "Telangana Academy for Skill and Knowledge (Govt. of Telangana)",
                        "JOB",
                        "CS,EC,EE,ME,IT,AIML,ALL",
                        "Telangana (College & Regional Drives)",
                        "Rs. 2.2 – Rs. 4.2 LPA (Entry Diploma Cadre)",
                        "State Government placement drives, resume workshops, and campus recruitment notifications specifically for final-year Polytechnic students across Telangana.",
                        "/posters/poster-task-telangana.svg",
                        "TASK Official Portal",
                        "https://task.telangana.gov.in/",
                        "Semester 5 & 6 Active"
                ),
                buildCurated(
                        "TGNPDCL-TRANSCO-SUBENG",
                        "Telangana Power Utilities (TGTRANSCO / TGNPDCL / TGSPSDCL) Sub-Engineer Track",
                        "Telangana Power Utilities & SCCL",
                        "JOB",
                        "EE,EC,ME,MIN,CE",
                        "Telangana State",
                        "Govt Pay Scale (Sub-Engineer / Junior Engineer)",
                        "Technical Diploma recruitment notifications and official portal tracking for Electrical, Electronics, Mechanical, Mining & Civil diploma final-year students.",
                        "/posters/poster-psu-core.svg",
                        "Telangana Govt Recruitment",
                        "https://www.tsnpdcl.in/",
                        "Official Notification"
                )
        );

        int count = 0;
        for (CareerOpportunity template : defaults) {
            CareerOpportunity existing = repository.findByExternalId(template.getExternalId()).orElse(null);
            if (existing == null) {
                repository.save(template);
                count++;
            }
        }
        return count;
    }

    private CareerOpportunity buildCurated(
            String extId, String title, String org, String type, String branches,
            String location, String stipend, String matter, String posterUrl,
            String source, String applyUrl, String deadline
    ) {
        CareerOpportunity op = new CareerOpportunity();
        op.setExternalId(extId);
        op.setTitle(title);
        op.setOrganization(org);
        op.setOpportunityType(type);
        op.setBranchTags(branches);
        op.setMinSemester(5);
        op.setLocation(location);
        op.setStipendOrSalary(stipend);
        op.setSummaryMatter(matter);
        op.setPosterUrl(posterUrl);
        op.setSourceName(source);
        op.setApplyUrl(applyUrl);
        op.setDeadlineDate(deadline);
        op.setActive(true);
        op.setFetchedAt(LocalDateTime.now(ZoneOffset.UTC));
        return op;
    }

    static boolean matchesBranch(String tagsCsv, String studentBranch) {
        if (tagsCsv == null || tagsCsv.isBlank()) return true;
        String[] parts = tagsCsv.toUpperCase(Locale.ROOT).split(",");
        for (String p : parts) {
            String trimmed = p.trim();
            if ("ALL".equals(trimmed) || trimmed.equals(studentBranch)) {
                return true;
            }
        }
        return false;
    }

    private static String classifyBranchesFromText(String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        List<String> tags = new ArrayList<>();
        if (lower.contains("software") || lower.contains("java") || lower.contains("python") || lower.contains("react")
                || lower.contains("web") || lower.contains("it ") || lower.contains("cloud") || lower.contains("qa")
                || lower.contains("developer")) {
            tags.add("CS");
            tags.add("IT");
            tags.add("AIML");
        }
        if (lower.contains("embedded") || lower.contains("electronics") || lower.contains("pcb") || lower.contains("vlsi")
                || lower.contains("iot") || lower.contains("hardware")) {
            tags.add("EC");
        }
        if (lower.contains("electrical") || lower.contains("power") || lower.contains("plc") || lower.contains("automation")) {
            tags.add("EE");
        }
        if (lower.contains("mechanical") || lower.contains("cad") || lower.contains("manufacturing") || lower.contains("cnc")) {
            tags.add("ME");
        }
        if (lower.contains("civil") || lower.contains("construction") || lower.contains("autocad")) {
            tags.add("CE");
        }
        if (tags.isEmpty()) return "ALL";
        return String.join(",", tags);
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }
}
