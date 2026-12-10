package com.polyconnect.service;

import com.polyconnect.config.CacheConfig;
import com.polyconnect.entity.Announcement;
import com.polyconnect.entity.User;
import com.polyconnect.repository.AnnouncementRepository;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class AnnouncementService {

    private final AnnouncementRepository announcementRepository;

    public AnnouncementService(AnnouncementRepository announcementRepository) {
        this.announcementRepository = announcementRepository;
    }

    @Cacheable(cacheNames = CacheConfig.PUBLIC_ANNOUNCEMENTS_CACHE, key = "'STATEWIDE'")
    @Transactional(readOnly = true)
    public List<Announcement> getPublicAnnouncements() {
        return announcementRepository.findByTargetScopeOrderByPublishedAtDesc("STATEWIDE");
    }

    @Cacheable(cacheNames = CacheConfig.PUBLIC_ANNOUNCEMENTS_CACHE, key = "'COLLEGE_' + #collegeId")
    @Transactional(readOnly = true)
    public List<Announcement> getCollegeAnnouncements(Long collegeId) {
        return announcementRepository.findTop10ByCollegeIdAndTargetScopeOrderByPublishedAtDesc(collegeId, "COLLEGE");
    }

    @CacheEvict(cacheNames = CacheConfig.PUBLIC_ANNOUNCEMENTS_CACHE, allEntries = true)
    @Transactional
    public Announcement createAnnouncement(Announcement announcementInput, User publishedBy) {
        Announcement announcement = new Announcement();
        announcement.setTitle(announcementInput.getTitle());
        announcement.setContent(announcementInput.getContent());
        announcement.setPriority(announcementInput.getPriority() != null ? announcementInput.getPriority() : "NORMAL");
        announcement.setTargetScope(announcementInput.getTargetScope() != null ? announcementInput.getTargetScope() : "STATEWIDE");
        announcement.setCollege(announcementInput.getCollege());
        announcement.setBranch(announcementInput.getBranch());
        announcement.setPublishedBy(publishedBy);
        announcement.setExpiresAt(announcementInput.getExpiresAt());

        return announcementRepository.save(announcement);
    }
}
