package com.polyconnect.controller;

import com.polyconnect.security.TenantContext;
import com.polyconnect.service.ComplaintService;
import com.polyconnect.service.ComplaintService.ComplaintViewDto;
import com.polyconnect.service.ComplaintService.CreateComplaintRequest;
import com.polyconnect.service.ComplaintService.HodRespondRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
public class ComplaintController {

    private final ComplaintService complaintService;

    public ComplaintController(ComplaintService complaintService) {
        this.complaintService = complaintService;
    }

    @GetMapping("/api/student/complaints")
    @PreAuthorize("hasRole('STUDENT')")
    public ResponseEntity<List<ComplaintViewDto>> getMyComplaints() {
        Long studentId = TenantContext.getCurrentUser().getId();
        return ResponseEntity.ok(complaintService.getMyComplaints(studentId));
    }

    @PostMapping("/api/student/complaints")
    @PreAuthorize("hasRole('STUDENT')")
    public ResponseEntity<ComplaintViewDto> submitComplaint(@RequestBody CreateComplaintRequest request) {
        Long studentId = TenantContext.getCurrentUser().getId();
        return ResponseEntity.ok(complaintService.submitComplaint(studentId, request));
    }

    @GetMapping("/api/hod/complaints")
    @PreAuthorize("hasRole('HOD')")
    public ResponseEntity<List<ComplaintViewDto>> getDepartmentComplaints() {
        return ResponseEntity.ok(complaintService.getDepartmentComplaintsForCurrentHod());
    }

    @PostMapping("/api/hod/complaints/{id}/respond")
    @PreAuthorize("hasRole('HOD')")
    public ResponseEntity<ComplaintViewDto> respondToComplaint(
            @PathVariable Long id,
            @RequestBody HodRespondRequest request
    ) {
        return ResponseEntity.ok(complaintService.respondToComplaint(id, request));
    }
}
