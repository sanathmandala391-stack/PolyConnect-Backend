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
    boolean existsByPinIgnoreCase(String pin);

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

    @Query("SELECT s.currentSemester FROM Student s WHERE s.id = :id")
    Optional<String> findSemesterById(@Param("id") Long id);

    @Query("SELECT s.branch.id FROM Student s WHERE s.id = :id AND s.branch IS NOT NULL")
    Optional<Long> findBranchIdByStudentId(@Param("id") Long id);

    @Query("SELECT s.branch.code FROM Student s WHERE s.id = :id AND s.branch IS NOT NULL")
    Optional<String> findBranchCodeByStudentId(@Param("id") Long id);

    @Query("""
        SELECT s FROM Student s
        LEFT JOIN FETCH s.college
        LEFT JOIN FETCH s.branch
        WHERE s.status = com.polyconnect.entity.UserStatus.APPROVED
          AND s.id <> :excludeId
          AND s.branch.id = :branchId
          AND (s.currentSemester LIKE '%5%' OR s.currentSemester LIKE '%6%')
        ORDER BY s.id DESC
    """)
    List<Student> findApprovedFinalYearStudentsByBranch(@Param("excludeId") Long excludeId, @Param("branchId") Long branchId, Pageable pageable);

    @Query("""
        SELECT s FROM Student s
        LEFT JOIN FETCH s.college
        LEFT JOIN FETCH s.branch
        WHERE s.status = com.polyconnect.entity.UserStatus.APPROVED
          AND s.id <> :excludeId
          AND s.currentSemester IS NOT NULL
          AND TRIM(s.currentSemester) <> ''
          AND s.currentSemester NOT LIKE '%5%'
          AND s.currentSemester NOT LIKE '%6%'
        ORDER BY s.id DESC
    """)
    List<Student> findApprovedBelowFinalYearStudents(@Param("excludeId") Long excludeId, Pageable pageable);

    @Query("""
        SELECT s FROM Student s
        LEFT JOIN FETCH s.college
        LEFT JOIN FETCH s.branch
        WHERE s.status = com.polyconnect.entity.UserStatus.APPROVED
          AND s.id <> :excludeId
          AND s.branch.id = :branchId
          AND s.currentSemester IS NOT NULL
          AND TRIM(s.currentSemester) <> ''
          AND s.currentSemester NOT LIKE '%5%'
          AND s.currentSemester NOT LIKE '%6%'
        ORDER BY s.id DESC
    """)
    List<Student> findApprovedBelowFinalYearStudentsByBranch(@Param("excludeId") Long excludeId, @Param("branchId") Long branchId, Pageable pageable);

    @Query("SELECT s FROM Student s LEFT JOIN FETCH s.college LEFT JOIN FETCH s.branch ORDER BY s.id DESC")
    List<Student> findAllWithOrg(Pageable pageable);

    @Query("SELECT s FROM Student s LEFT JOIN FETCH s.college LEFT JOIN FETCH s.branch WHERE s.status = com.polyconnect.entity.UserStatus.APPROVED")
    List<Student> findAllApprovedWithOrg();
}
