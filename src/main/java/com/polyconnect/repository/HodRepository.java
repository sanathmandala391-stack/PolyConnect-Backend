package com.polyconnect.repository;

import com.polyconnect.entity.Hod;
import com.polyconnect.entity.UserStatus;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface HodRepository extends JpaRepository<Hod, Long> {
    Optional<Hod> findByCollegeIdAndBranchId(Long collegeId, Long branchId);

    Optional<Hod> findFirstByCollegeIdAndBranchIdAndStatusIn(
        Long collegeId,
        Long branchId,
        List<UserStatus> statuses
    );

    @Query("SELECT COUNT(h) > 0 FROM Hod h WHERE h.college.id = :collegeId AND h.branch.id = :branchId AND h.status IN :statuses AND h.id <> :excludeId")
    boolean existsOtherByCollegeIdAndBranchIdAndStatusIn(
        @Param("collegeId") Long collegeId,
        @Param("branchId") Long branchId,
        @Param("statuses") List<UserStatus> statuses,
        @Param("excludeId") Long excludeId
    );

    @Query("SELECT COUNT(h) > 0 FROM Hod h WHERE LOWER(TRIM(h.employeeId)) = LOWER(TRIM(:employeeId)) AND h.status IN :statuses")
    boolean existsByEmployeeIdIgnoreCaseAndStatusIn(
        @Param("employeeId") String employeeId,
        @Param("statuses") List<UserStatus> statuses
    );

    @Query("SELECT h FROM Hod h LEFT JOIN FETCH h.college LEFT JOIN FETCH h.branch ORDER BY h.id DESC")
    List<Hod> findAllWithOrg(Pageable pageable);
}
