package com.polyconnect.ai.security;

import com.polyconnect.entity.Role;
import com.polyconnect.entity.Student;
import com.polyconnect.exception.ResourceNotFoundException;
import com.polyconnect.repository.StudentRepository;
import com.polyconnect.security.TenantContext;
import com.polyconnect.security.UserPrincipal;
import org.springframework.security.access.AccessDeniedException;

public final class StudentContext {

    private StudentContext() {}

    /**
     * Resolves the authenticated student strictly from the verified JWT SecurityContext.
     * Prevents IDOR and cross-student data leakage.
     * Rejects GUESTS, LECTURERS, HODs, and ADMINs.
     */
    public static Student getAuthenticatedStudent(StudentRepository studentRepository) {
        UserPrincipal principal = TenantContext.getCurrentUser();
        if (principal == null || principal.getRole() != Role.STUDENT) {
            throw new AccessDeniedException("Access to PolyConnect AI Student Assistant is restricted strictly to verified Polytechnic students.");
        }
        return studentRepository.findById(principal.getId())
                .orElseThrow(() -> new ResourceNotFoundException("Student record not found for authenticated ID: " + principal.getId()));
    }

    public static String getAuthenticatedPin() {
        UserPrincipal principal = TenantContext.getCurrentUser();
        if (principal == null || principal.getRole() != Role.STUDENT) {
            throw new AccessDeniedException("Access restricted strictly to verified students.");
        }
        return principal.getUsername();
    }
}
