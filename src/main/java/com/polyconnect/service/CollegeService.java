package com.polyconnect.service;

import com.polyconnect.config.CacheConfig;
import com.polyconnect.entity.Branch;
import com.polyconnect.entity.College;
import com.polyconnect.entity.CollegeBranch;
import com.polyconnect.entity.Community;
import com.polyconnect.exception.InvalidPinException;
import com.polyconnect.repository.BranchRepository;
import com.polyconnect.repository.CollegeBranchRepository;
import com.polyconnect.repository.CollegeRepository;
import com.polyconnect.repository.CommunityRepository;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
public class CollegeService {

    private final CollegeRepository collegeRepository;
    private final BranchRepository branchRepository;
    private final CollegeBranchRepository collegeBranchRepository;
    private final CommunityRepository communityRepository;

    public CollegeService(
        CollegeRepository collegeRepository,
        BranchRepository branchRepository,
        CollegeBranchRepository collegeBranchRepository,
        CommunityRepository communityRepository
    ) {
        this.collegeRepository = collegeRepository;
        this.branchRepository = branchRepository;
        this.collegeBranchRepository = collegeBranchRepository;
        this.communityRepository = communityRepository;
    }

    /**
     * Fetches all active colleges + their branch codes in 2 batch queries (eliminates N+1)
     * and caches the public catalog in Caffeine memory.
     */
    @Cacheable(cacheNames = CacheConfig.PUBLIC_COLLEGES_CACHE)
    @Transactional(readOnly = true)
    public List<College> getAllActiveColleges() {
        List<College> colleges = collegeRepository.findByActiveTrue();
        Map<Long, List<String>> branchCodesByCollege = collegeBranchRepository.findAllActiveWithBranch()
            .stream()
            .collect(Collectors.groupingBy(
                cb -> cb.getCollege().getId(),
                Collectors.mapping(cb -> cb.getBranch().getCode(), Collectors.toList())
            ));

        for (College college : colleges) {
            college.setBranchCodes(branchCodesByCollege.getOrDefault(college.getId(), new ArrayList<>()));
        }
        return colleges;
    }

    @Cacheable(cacheNames = CacheConfig.PUBLIC_BRANCHES_CACHE)
    @Transactional(readOnly = true)
    public List<Branch> getAllActiveBranches() {
        return branchRepository.findByActiveTrue();
    }

    @CacheEvict(cacheNames = {CacheConfig.PUBLIC_COLLEGES_CACHE, CacheConfig.PUBLIC_BRANCHES_CACHE}, allEntries = true)
    @Transactional
    public College createCollege(College collegeInput, List<String> offeredBranchCodes) {
        if (collegeRepository.existsByCode(collegeInput.getCode())) {
            throw new InvalidPinException("College with code '" + collegeInput.getCode() + "' already exists.");
        }

        College college = collegeRepository.save(collegeInput);

        // Associate offered branches
        if (offeredBranchCodes != null && !offeredBranchCodes.isEmpty()) {
            List<CollegeBranch> newBranches = new ArrayList<>();
            for (String branchCode : offeredBranchCodes) {
                branchRepository.findByCode(branchCode).ifPresent(branch ->
                    newBranches.add(new CollegeBranch(college, branch, 60))
                );
            }
            if (!newBranches.isEmpty()) {
                collegeBranchRepository.saveAll(newBranches);
            }
        }

        // Auto-create college community board
        String slug = "college-" + college.getCode().toLowerCase();
        if (communityRepository.findBySlug(slug).isEmpty()) {
            Community community = new Community();
            community.setName(college.getName() + " Community");
            community.setSlug(slug);
            community.setDescription("Official student & staff forum for " + college.getName());
            community.setCommunityType("COLLEGE");
            community.setCollege(college);
            communityRepository.save(community);
        }

        college.setBranchCodes(offeredBranchCodes);
        return college;
    }
}
