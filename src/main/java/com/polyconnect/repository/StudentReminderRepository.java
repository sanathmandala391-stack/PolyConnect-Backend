package com.polyconnect.repository;

import com.polyconnect.entity.StudentReminder;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface StudentReminderRepository extends JpaRepository<StudentReminder, Long> {
    List<StudentReminder> findByStudentIdOrderByCompletedAscDueDateAscCreatedAtDesc(Long studentId);
    Optional<StudentReminder> findByIdAndStudentId(Long id, Long studentId);
}
