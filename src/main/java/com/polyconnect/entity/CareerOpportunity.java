package com.polyconnect.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

@Entity
@Table(name = "career_opportunities")
public class CareerOpportunity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "external_id", nullable = false, unique = true, length = 180)
    private String externalId;

    @Column(nullable = false, length = 250)
    private String title;

    @Column(nullable = false, length = 180)
    private String organization;

    @Column(name = "opportunity_type", nullable = false, length = 40)
    private String opportunityType; // JOB, INTERNSHIP, APPRENTICESHIP

    @Column(name = "branch_tags", nullable = false, length = 200)
    private String branchTags = "ALL";

    @Column(name = "min_semester", nullable = false)
    private int minSemester = 5;

    @Column(nullable = false, length = 150)
    private String location = "Telangana / India";

    @Column(name = "stipend_or_salary", length = 120)
    private String stipendOrSalary;

    @Column(name = "summary_matter", nullable = false, columnDefinition = "TEXT")
    private String summaryMatter;

    @Column(name = "poster_url", length = 600)
    private String posterUrl;

    @Column(name = "source_name", nullable = false, length = 120)
    private String sourceName;

    @Column(name = "apply_url", nullable = false, length = 600)
    private String applyUrl;

    @Column(name = "deadline_date", length = 40)
    private String deadlineDate;

    @Column(nullable = false)
    private boolean active = true;

    @Column(name = "fetched_at", nullable = false)
    private LocalDateTime fetchedAt = LocalDateTime.now(ZoneOffset.UTC);

    public CareerOpportunity() {}

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getExternalId() { return externalId; }
    public void setExternalId(String externalId) { this.externalId = externalId; }

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }

    public String getOrganization() { return organization; }
    public void setOrganization(String organization) { this.organization = organization; }

    public String getOpportunityType() { return opportunityType; }
    public void setOpportunityType(String opportunityType) { this.opportunityType = opportunityType; }

    public String getBranchTags() { return branchTags; }
    public void setBranchTags(String branchTags) { this.branchTags = branchTags; }

    public int getMinSemester() { return minSemester; }
    public void setMinSemester(int minSemester) { this.minSemester = minSemester; }

    public String getLocation() { return location; }
    public void setLocation(String location) { this.location = location; }

    public String getStipendOrSalary() { return stipendOrSalary; }
    public void setStipendOrSalary(String stipendOrSalary) { this.stipendOrSalary = stipendOrSalary; }

    public String getSummaryMatter() { return summaryMatter; }
    public void setSummaryMatter(String summaryMatter) { this.summaryMatter = summaryMatter; }

    public String getPosterUrl() { return posterUrl; }
    public void setPosterUrl(String posterUrl) { this.posterUrl = posterUrl; }

    public String getSourceName() { return sourceName; }
    public void setSourceName(String sourceName) { this.sourceName = sourceName; }

    public String getApplyUrl() { return applyUrl; }
    public void setApplyUrl(String applyUrl) { this.applyUrl = applyUrl; }

    public String getDeadlineDate() { return deadlineDate; }
    public void setDeadlineDate(String deadlineDate) { this.deadlineDate = deadlineDate; }

    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }

    public LocalDateTime getFetchedAt() { return fetchedAt; }
    public void setFetchedAt(LocalDateTime fetchedAt) { this.fetchedAt = fetchedAt; }
}
