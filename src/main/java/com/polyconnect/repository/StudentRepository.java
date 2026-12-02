package com.polyconnect.repository;

import com.polyconnect.entity.Student;
import com.polyconnect.entity.UserStatus;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface StudentRepository extends JpaRepository<Student, Long> {
    Optional<Student> findByPin(String pin);
    boolean existsByPin(String pin);

    // Multi-tenant scoped queries for HOD
    @Query("SELECT s FROM Student s LEFT JOIN FETCH s.college LEFT JOIN FETCH s.branch WHERE s.college.id = :collegeId AND s.branch.id = :branchId")
    List<Student> findByCollegeIdAndBranchId(@Param("collegeId") Long collegeId, @Param("branchId") Long branchId);

    List<Student> findByCollegeIdAndBranchIdAndStatus(Long collegeId, Long branchId, UserStatus status);
    List<Student> findByStatus(UserStatus status);
    List<Student> findByCollegeIdAndBranchIdAndDetentionRiskTrue(Long collegeId, Long branchId);

    @Query("""
        SELECT s FROM Student s
        WHERE s.status = :status
          AND s.whatsappOptIn = true
          AND s.phoneNumber IS NOT NULL
          AND TRIM(s.phoneNumber) <> ''
    """)
    List<Student> findWhatsAppEligibleStudents(@Param("status") UserStatus status);

    @Query("SELECT s FROM Student s WHERE s.college.id = :collegeId AND s.branch.id = :branchId AND s.status = 'APPROVED'")
    List<Student> findApprovedStudentsByDepartment(@Param("collegeId") Long collegeId, @Param("branchId") Long branchId);

    @Query("""
        SELECT s FROM Student s
        LEFT JOIN FETCH s.college
        LEFT JOIN FETCH s.branch
        WHERE s.status = com.polyconnect.entity.UserStatus.APPROVED
          AND s.id <> :excludeId
          AND (s.currentSemester LIKE '%5%' OR s.currentSemester LIKE '%6%')
        ORDER BY s.id DESC
    """)
    List<Student> findApprovedFinalYearStudents(@Param("excludeId") Long excludeId, Pageable pageable);

    @Query("SELECT s FROM Student s LEFT JOIN FETCH s.college LEFT JOIN FETCH s.branch ORDER BY s.id DESC")
    List<Student> findAllWithOrg(Pageable pageable);
}
