package com.polyconnect.repository;

import com.polyconnect.entity.Attendance;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface AttendanceRepository extends JpaRepository<Attendance, Long> {
    Optional<Attendance> findByStudentPin(String studentPin);
    List<Attendance> findByCollegeIdAndBranchId(Long collegeId, Long branchId);
    List<Attendance> findByCollegeIdAndBranchIdAndDetentionRiskTrue(Long collegeId, Long branchId);
    List<Attendance> findByDetentionRiskTrue();
    long countByDetentionRiskTrue();

    @Query("SELECT AVG(a.examEligibilityPercentage) FROM Attendance a WHERE a.collegeId = :collegeId AND a.branchId = :branchId")
    Double findAverageExamEligibilityByDepartment(@Param("collegeId") Long collegeId, @Param("branchId") Long branchId);
}
