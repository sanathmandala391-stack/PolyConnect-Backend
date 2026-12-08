package com.polyconnect.repository;

import com.polyconnect.entity.StudentConsent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface StudentConsentRepository extends JpaRepository<StudentConsent, Long> {
    Optional<StudentConsent> findByStudentId(Long studentId);
}
