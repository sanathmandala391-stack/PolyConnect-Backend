package com.polyconnect.service;

import com.polyconnect.dto.OneAlertDtos.TargetCriteria;
import com.polyconnect.entity.Role;
import com.polyconnect.entity.Student;
import com.polyconnect.entity.User;
import com.polyconnect.entity.UserStatus;
import com.polyconnect.repository.StudentRepository;
import com.polyconnect.repository.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Resolves affected recipients cleanly using authenticated organization and academic attributes
 * (college, branch, semester, scheme, role) without exposing student PII across callers.
 */
@Service
public class NotificationTargetingService {

    private final StudentRepository studentRepository;
    private final UserRepository userRepository;

    public NotificationTargetingService(
        StudentRepository studentRepository,
        UserRepository userRepository
    ) {
        this.studentRepository = studentRepository;
        this.userRepository = userRepository;
    }

    @Transactional(readOnly = true)
    public List<User> resolveTargetUsers(TargetCriteria criteria) {
        if (criteria == null) {
            return new ArrayList<>(studentRepository.findAllApprovedWithOrg());
        }

        String roleFilter = normalize(criteria.targetRole());
        if ("HOD".equals(roleFilter)) {
            return filterUsersByOrg(userRepository.findByRoleAndStatus(Role.HOD, UserStatus.APPROVED), criteria);
        }
        if ("LECTURER".equals(roleFilter)) {
            return filterUsersByOrg(userRepository.findByRoleAndStatus(Role.LECTURER, UserStatus.APPROVED), criteria);
        }
        if ("ALL".equals(roleFilter)) {
            List<User> combined = new ArrayList<>();
            combined.addAll(resolveMatchingStudents(criteria));
            combined.addAll(filterUsersByOrg(userRepository.findByRoleAndStatus(Role.HOD, UserStatus.APPROVED), criteria));
            combined.addAll(filterUsersByOrg(userRepository.findByRoleAndStatus(Role.LECTURER, UserStatus.APPROVED), criteria));
            return combined;
        }

        // Default target role: APPROVED students matching profile criteria
        return new ArrayList<>(resolveMatchingStudents(criteria));
    }

    private List<Student> resolveMatchingStudents(TargetCriteria criteria) {
        String collegeFilter = normalize(criteria.collegeCode());
        String branchFilter = normalize(criteria.branchCode());
        String semFilter = normalizeSemester(criteria.semester());
        String schemeFilter = normalize(criteria.schemeCode());

        List<Student> approved = studentRepository.findAllApprovedWithOrg();
        List<Student> matched = new ArrayList<>();
        for (Student s : approved) {
            if (!matchesOrg(s.getCollege() != null ? s.getCollege().getCode() : null, collegeFilter)) continue;
            if (!matchesOrg(s.getBranch() != null ? s.getBranch().getCode() : null, branchFilter)) continue;
            if (!semFilter.isEmpty()) {
                String stuSem = normalizeSemester(s.getCurrentSemester());
                if (!stuSem.equals(semFilter)) continue;
            }
            if (!schemeFilter.isEmpty()) {
                String stuScheme = normalize(s.getSchemeCode());
                if (!stuScheme.equals(schemeFilter)) continue;
            }
            matched.add(s);
        }
        return matched;
    }

    private List<User> filterUsersByOrg(List<User> users, TargetCriteria criteria) {
        String collegeFilter = normalize(criteria.collegeCode());
        String branchFilter = normalize(criteria.branchCode());
        List<User> out = new ArrayList<>();
        for (User u : users) {
            if (!matchesOrg(u.getCollege() != null ? u.getCollege().getCode() : null, collegeFilter)) continue;
            if (!matchesOrg(u.getBranch() != null ? u.getBranch().getCode() : null, branchFilter)) continue;
            out.add(u);
        }
        return out;
    }

    private static boolean matchesOrg(String actual, String filter) {
        if (filter.isEmpty() || "ALL".equals(filter)) return true;
        return actual != null && actual.trim().toUpperCase(Locale.ROOT).equals(filter);
    }

    private static String normalize(String s) {
        return s == null ? "" : s.trim().toUpperCase(Locale.ROOT);
    }

    private static String normalizeSemester(String s) {
        if (s == null || s.isBlank() || "ALL".equalsIgnoreCase(s.trim())) return "";
        String cleaned = s.trim().toUpperCase(Locale.ROOT).replace("SEM", "").replaceAll("[^0-9]", "");
        return cleaned.isEmpty() ? s.trim().toUpperCase(Locale.ROOT) : cleaned + "SEM";
    }
}
