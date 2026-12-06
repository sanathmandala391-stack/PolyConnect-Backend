package com.polyconnect.controller;

import com.polyconnect.entity.Hod;
import com.polyconnect.entity.Role;
import com.polyconnect.entity.Student;
import com.polyconnect.entity.User;
import com.polyconnect.repository.UserRepository;
import com.polyconnect.security.TenantContext;
import com.polyconnect.security.UserPrincipal;
import com.polyconnect.service.AuthService;
import com.polyconnect.service.PasswordResetService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;
    private final UserRepository userRepository;
    private final PasswordResetService passwordResetService;
    private final Map<String, Object> studentPinLocks = new ConcurrentHashMap<>();
    private final Map<String, Object> hodBranchLocks = new ConcurrentHashMap<>();

    public AuthController(
        AuthService authService,
        UserRepository userRepository,
        PasswordResetService passwordResetService
    ) {
        this.authService = authService;
        this.userRepository = userRepository;
        this.passwordResetService = passwordResetService;
    }

    @PostMapping("/register/student")
    public ResponseEntity<Map<String, Object>> registerStudent(
        @RequestBody Student student,
        @RequestParam String collegeCode,
        @RequestParam String branchCode
    ) {
        String pinKey = student.getPin() != null ? student.getPin().trim().toUpperCase() : "EMPTY";
        Object lock = studentPinLocks.computeIfAbsent(pinKey, k -> new Object());
        Student created;
        synchronized (lock) {
            created = authService.registerStudent(student, collegeCode, branchCode);
        }
        Map<String, Object> response = new HashMap<>();
        response.put("success", true);
        response.put("message", "Registration submitted successfully. Pending approval from department HOD.");
        response.put("pin", created.getPin());
        response.put("status", created.getStatus());
        return ResponseEntity.ok(response);
    }

    @GetMapping("/hod/availability")
    public ResponseEntity<Map<String, Object>> checkHodAvailability(
        @RequestParam String collegeCode,
        @RequestParam String branchCode
    ) {
        return ResponseEntity.ok(authService.checkHodBranchAvailability(collegeCode, branchCode));
    }

    @PostMapping("/register/hod")
    public ResponseEntity<Map<String, Object>> registerHod(
        @RequestBody Hod hod,
        @RequestParam String collegeCode,
        @RequestParam String branchCode
    ) {
        String branchKey = (collegeCode != null ? collegeCode.trim().toUpperCase() : "")
                + "|" + (branchCode != null ? branchCode.trim().toUpperCase() : "");
        Object lock = hodBranchLocks.computeIfAbsent(branchKey, k -> new Object());
        Hod created;
        synchronized (lock) {
            created = authService.registerHod(hod, collegeCode, branchCode);
        }
        Map<String, Object> response = new HashMap<>();
        response.put("success", true);
        response.put("message", "HOD Registration submitted successfully. Pending verification from system Admin.");
        response.put("email", created.getEmail());
        response.put("status", created.getStatus());
        return ResponseEntity.ok(response);
    }

    @PostMapping("/login")
    public ResponseEntity<Map<String, Object>> login(@RequestBody Map<String, String> loginRequest) {
        String identifier = loginRequest.get("identifier");
        String password = loginRequest.get("password");

        User user = authService.login(identifier, password);

        Map<String, Object> response = new HashMap<>();
        response.put("success", true);
        response.put("token", user.getToken());
        response.put("user", user);
        return ResponseEntity.ok(response);
    }

    @GetMapping("/me")
    public ResponseEntity<Map<String, Object>> getCurrentUser() {
        UserPrincipal principal = TenantContext.getCurrentUser();
        User user = userRepository.findByIdWithOrg(principal.getId()).orElseThrow();

        Map<String, Object> response = new HashMap<>();
        response.put("success", true);
        response.put("user", user);
        return ResponseEntity.ok(response);
    }

    @PostMapping("/forgot-password")
    public ResponseEntity<Map<String, Object>> forgotPassword(@RequestBody Map<String, String> body) {
        try {
            return ResponseEntity.ok(
                passwordResetService.requestPasswordResetOtp(body.get("identifier"), body.get("email"))
            );
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of("success", false, "message", ex.getMessage()));
        } catch (IllegalStateException ex) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(Map.of("success", false, "message", ex.getMessage()));
        }
    }

    @PostMapping("/reset-password")
    public ResponseEntity<Map<String, Object>> resetPassword(@RequestBody Map<String, String> body) {
        try {
            return ResponseEntity.ok(
                passwordResetService.verifyOtpAndResetPassword(
                    body.get("identifier"),
                    body.get("email"),
                    body.get("otp"),
                    body.get("newPassword")
                )
            );
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of("success", false, "message", ex.getMessage()));
        }
    }
}
