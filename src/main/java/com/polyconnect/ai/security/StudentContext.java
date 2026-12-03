package com.polyconnect.ai.security;

import com.polyconnect.entity.Role;
import com.polyconnect.entity.Student;
import com.polyconnect.exception.ResourceNotFoundException;
import com.polyconnect.repository.StudentRepository;
import com.polyconnect.security.TenantContext;
import com.polyconnect.security.UserPrincipal;
import org.springframework.security.access.AccessDeniedException;

public final class StudentContext {

    private static final ThreadLocal<Student> REQUEST_SCOPED_STUDENT = new ThreadLocal<>();

    private StudentContext() {}

    public static void setScopedStudent(Student student) {
        REQUEST_SCOPED_STUDENT.set(student);
    }

    public static Student getScopedStudent() {
        return REQUEST_SCOPED_STUDENT.get();
    }

    public static Long getCurrentStudentIdOrNull() {
        Student s = REQUEST_SCOPED_STUDENT.get();
        if (s != null && s.getId() != null) return s.getId();
        try {
            UserPrincipal principal = TenantContext.getCurrentUser();
            return principal != null ? principal.getId() : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    public static void clearScopedStudent() {
        REQUEST_SCOPED_STUDENT.remove();
    }

    /**
     * Resolves the authenticated student strictly from the verified JWT SecurityContext.
     * Reuses request-scoped ThreadLocal student when already authenticated within the same AI request.
     */
    public static Student getAuthenticatedStudent(StudentRepository studentRepository) {
        UserPrincipal principal = TenantContext.getCurrentUser();
        if (principal == null || principal.getRole() != Role.STUDENT) {
            throw new AccessDeniedException("Access to PolyConnect AI Student Assistant is restricted strictly to verified Polytechnic students.");
        }

        Student cached = REQUEST_SCOPED_STUDENT.get();
        if (cached != null && cached.getId() != null && cached.getId().equals(principal.getId())) {
            return cached;
        }

        Student loaded = studentRepository.findById(principal.getId())
                .orElseThrow(() -> new ResourceNotFoundException("Student record not found for authenticated ID: " + principal.getId()));
        REQUEST_SCOPED_STUDENT.set(loaded);
        return loaded;
    }

    public static String getAuthenticatedPin() {
        UserPrincipal principal = TenantContext.getCurrentUser();
        if (principal == null || principal.getRole() != Role.STUDENT) {
            throw new AccessDeniedException("Access restricted strictly to verified students.");
        }
        return principal.getUsername();
    }
}
