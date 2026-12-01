package com.polyconnect.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.polyconnect.config.CacheConfig;
import com.polyconnect.entity.SbtetExamMonthYear;
import com.polyconnect.entity.SbtetExamType;
import com.polyconnect.entity.SbtetScheme;
import com.polyconnect.entity.SbtetSemester;
import com.polyconnect.integration.sbtet.SbtetClient;
import com.polyconnect.repository.SbtetExamMonthYearRepository;
import com.polyconnect.repository.SbtetExamTypeRepository;
import com.polyconnect.repository.SbtetSchemeRepository;
import com.polyconnect.repository.SbtetSemesterRepository;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

@Service
public class SbtetResultService {

    private final SbtetClient sbtetClient;
    private final SbtetSchemeRepository schemeRepository;
    private final SbtetExamTypeRepository examTypeRepository;
    private final SbtetSemesterRepository semesterRepository;
    private final SbtetExamMonthYearRepository examMonthYearRepository;

    public SbtetResultService(
        SbtetClient sbtetClient,
        SbtetSchemeRepository schemeRepository,
        SbtetExamTypeRepository examTypeRepository,
        SbtetSemesterRepository semesterRepository,
        SbtetExamMonthYearRepository examMonthYearRepository
    ) {
        this.sbtetClient = sbtetClient;
        this.schemeRepository = schemeRepository;
        this.examTypeRepository = examTypeRepository;
        this.semesterRepository = semesterRepository;
        this.examMonthYearRepository = examMonthYearRepository;
    }

    /**
     * Stateless proxy call for Semester Results.
     */
    public Map<String, Object> fetchSemesterResults(int examMonthYearId, String pin, int schemeId, int semYearId, int studentTypeId) {
        return sbtetClient.getSemesterResults(examMonthYearId, pin, schemeId, semYearId, studentTypeId);
    }


    /**
     * Stateless proxy call for Consolidated Results.
     */
    public Map<String, Object> fetchConsolidatedResults(String pin) {
        return sbtetClient.getConsolidatedResults(pin);
    }

    /**
     * Stateless proxy call for Attendance Report / Student details.
     */
    public Map<String, Object> getStudentAttendanceReport(String pin) {
        return sbtetClient.getAttendanceReport(pin);
    }

    /**
     * Stateless proxy call for Mid Results.
     */
    public Map<String, Object> fetchMidResults(int examTypeId, String pin, int schemeId, int semYearId) {
        return sbtetClient.getMidResults(examTypeId, pin, schemeId, semYearId);
    }

    @Cacheable(cacheNames = CacheConfig.SBTET_DISCOVERY_CACHE, key = "'schemes'")
    @Transactional(readOnly = true)
    public List<SbtetScheme> getActiveSchemes() {
        return schemeRepository.findByActiveTrue();
    }

    @Cacheable(cacheNames = CacheConfig.SBTET_DISCOVERY_CACHE, key = "'examTypes'")
    @Transactional(readOnly = true)
    public List<SbtetExamType> getActiveExamTypes() {
        return examTypeRepository.findByActiveTrue();
    }

    @Cacheable(cacheNames = CacheConfig.SBTET_DISCOVERY_CACHE, key = "'semesters'")
    @Transactional(readOnly = true)
    public List<SbtetSemester> getActiveSemesters() {
        return semesterRepository.findByActiveTrueOrderBySequenceIdAsc();
    }

    @Cacheable(cacheNames = CacheConfig.SBTET_DISCOVERY_CACHE, key = "'examMonthYears'")
    @Transactional(readOnly = true)
    public List<SbtetExamMonthYear> getExamMonthYears() {
        return examMonthYearRepository.findByActiveTrueOrderBySbtetIdDesc();
    }

    @Cacheable(cacheNames = CacheConfig.SBTET_DISCOVERY_CACHE, key = "'liveSchemes'")
    public JsonNode getLiveSchemeDiscovery() {
        return sbtetClient.getSchemeDiscovery();
    }

    @Cacheable(cacheNames = CacheConfig.SBTET_DISCOVERY_CACHE, key = "'liveExamTypes'")
    public JsonNode getLiveExamTypeDiscovery() {
        return sbtetClient.getExamTypeDiscovery();
    }
}
