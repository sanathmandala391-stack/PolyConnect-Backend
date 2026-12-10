package com.polyconnect.repository;

import com.polyconnect.entity.DiplomaSubjectProgress;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface DiplomaSubjectProgressRepository extends JpaRepository<DiplomaSubjectProgress, Long> {
    List<DiplomaSubjectProgress> findByStudentIdOrderBySemIdAscSubjectOrderAscSubjectCodeAsc(Long studentId);
    Optional<DiplomaSubjectProgress> findByStudentIdAndSemIdAndSubjectCode(Long studentId, Integer semId, String subjectCode);
}
