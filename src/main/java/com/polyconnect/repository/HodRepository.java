package com.polyconnect.repository;

import com.polyconnect.entity.Hod;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface HodRepository extends JpaRepository<Hod, Long> {
    Optional<Hod> findByCollegeIdAndBranchId(Long collegeId, Long branchId);

    @Query("SELECT h FROM Hod h LEFT JOIN FETCH h.college LEFT JOIN FETCH h.branch ORDER BY h.id DESC")
    List<Hod> findAllWithOrg(Pageable pageable);
}
