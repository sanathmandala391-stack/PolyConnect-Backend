package com.polyconnect.repository;

import com.polyconnect.entity.StudentSyllabusProgress;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface StudentSyllabusProgressRepository extends JpaRepository<StudentSyllabusProgress, Long> {
    List<StudentSyllabusProgress> findByStudentIdOrderBySemesterAscSubjectCodeAsc(Long studentId);
    Optional<StudentSyllabusProgress> findByIdAndStudentId(Long id, Long studentId);
}
