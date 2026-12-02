package com.polyconnect.repository;

import com.polyconnect.entity.ResultNotificationRecord;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface ResultNotificationRecordRepository extends JpaRepository<ResultNotificationRecord, Long> {
    List<ResultNotificationRecord> findByStudentPin(String studentPin);
}
