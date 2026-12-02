package com.polyconnect.repository;

import com.polyconnect.entity.CertificateApplication;
import com.polyconnect.entity.CertificateStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface CertificateApplicationRepository extends JpaRepository<CertificateApplication, Long> {

    @Query("""
        SELECT c FROM CertificateApplication c
        LEFT JOIN FETCH c.student
        LEFT JOIN FETCH c.college
        LEFT JOIN FETCH c.branch
        WHERE c.student.id = :studentId
        ORDER BY c.createdAt DESC
    """)
    List<CertificateApplication> findByStudentIdWithDetails(@Param("studentId") Long studentId);

    @Query("""
        SELECT c FROM CertificateApplication c
        LEFT JOIN FETCH c.student
        LEFT JOIN FETCH c.college
        LEFT JOIN FETCH c.branch
        WHERE c.college.id = :collegeId
          AND c.branch.id = :branchId
        ORDER BY c.createdAt DESC
    """)
    List<CertificateApplication> findByDepartmentWithDetails(
        @Param("collegeId") Long collegeId,
        @Param("branchId") Long branchId
    );

    @Query("""
        SELECT c FROM CertificateApplication c
        LEFT JOIN FETCH c.student
        LEFT JOIN FETCH c.college
        LEFT JOIN FETCH c.branch
        WHERE c.college.id = :collegeId
          AND c.branch.id = :branchId
          AND c.status = :status
        ORDER BY c.createdAt DESC
    """)
    List<CertificateApplication> findByDepartmentAndStatusWithDetails(
        @Param("collegeId") Long collegeId,
        @Param("branchId") Long branchId,
        @Param("status") CertificateStatus status
    );

    long countByCollegeIdAndBranchIdAndStatusIn(
        Long collegeId,
        Long branchId,
        List<CertificateStatus> statuses
    );
}
