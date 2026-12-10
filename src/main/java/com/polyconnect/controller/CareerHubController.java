package com.polyconnect.controller;

import com.polyconnect.entity.Student;
import com.polyconnect.exception.ResourceNotFoundException;
import com.polyconnect.repository.StudentRepository;
import com.polyconnect.security.TenantContext;
import com.polyconnect.service.CareerHubService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/student/career-hub")
@PreAuthorize("hasRole('STUDENT')")
public class CareerHubController {

    private final CareerHubService careerHubService;
    private final StudentRepository studentRepository;

    public CareerHubController(CareerHubService careerHubService, StudentRepository studentRepository) {
        this.careerHubService = careerHubService;
        this.studentRepository = studentRepository;
    }

    @GetMapping
    public ResponseEntity<Map<String, Object>> getCareerHub() {
        Long studentId = TenantContext.getCurrentUser().getId();
        Student student = studentRepository.findById(studentId)
                .orElseThrow(() -> new ResourceNotFoundException("Student record not found."));
        return ResponseEntity.ok(careerHubService.getCareerHubForStudent(student));
    }

    @PostMapping("/refresh")
    public ResponseEntity<Map<String, Object>> refreshFeed() {
        Long studentId = TenantContext.getCurrentUser().getId();
        Student student = studentRepository.findById(studentId)
                .orElseThrow(() -> new ResourceNotFoundException("Student record not found."));
        if (!careerHubService.isFinalYearSemester(student.getCurrentSemester())) {
            return ResponseEntity.status(403).body(Map.of(
                    "eligible", false,
                    "message", "Only 5th & 6th semester final-year students can refresh Career Hub."
            ));
        }
        int updated = careerHubService.refreshLiveAndOfficialOpportunities();
        Map<String, Object> result = new java.util.LinkedHashMap<>(careerHubService.getCareerHubForStudent(student));
        result.put("refreshedCount", updated);
        return ResponseEntity.ok(result);
    }
}
