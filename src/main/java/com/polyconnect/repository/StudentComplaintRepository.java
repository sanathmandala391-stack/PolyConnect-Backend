package com.polyconnect.repository;

import com.polyconnect.entity.StudentComplaint;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface StudentComplaintRepository extends JpaRepository<StudentComplaint, Long> {
    List<StudentComplaint> findByStudentIdOrderByCreatedAtDesc(Long studentId);
    Optional<StudentComplaint> findByIdAndStudentId(Long id, Long studentId);
    List<StudentComplaint> findByCollegeIdAndBranchIdOrderByCreatedAtDesc(Long collegeId, Long branchId);
    Optional<StudentComplaint> findByIdAndCollegeIdAndBranchId(Long id, Long collegeId, Long branchId);
    long countByCollegeIdAndBranchIdAndStatusIn(Long collegeId, Long branchId, List<String> statuses);
}
