package com.polyconnect.service;

import com.polyconnect.entity.Student;
import com.polyconnect.entity.User;
import com.polyconnect.repository.UserRepository;
import com.polyconnect.security.CustomUserDetailsService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class PasswordResetService {

    private static final long OTP_TTL_SECONDS = 600; // 10 minutes
    private static final int MAX_ATTEMPTS = 5;

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final EmailService emailService;
    private final CustomUserDetailsService customUserDetailsService;
    private final SecureRandom secureRandom = new SecureRandom();
    private final Map<Long, OtpEntry> otpStore = new ConcurrentHashMap<>();

    public PasswordResetService(
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            EmailService emailService,
            CustomUserDetailsService customUserDetailsService
    ) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.emailService = emailService;
        this.customUserDetailsService = customUserDetailsService;
    }

    public Map<String, Object> requestPasswordResetOtp(String identifier, String email) {
        String id = identifier != null ? identifier.trim() : "";
        String em = email != null ? email.trim() : "";
        if (id.isEmpty() || em.isEmpty()) {
            throw new IllegalArgumentException("User Pin Number and Registered Email are required.");
        }
        if (!emailService.isEmailConfigured()) {
            throw new IllegalStateException("Email service is not configured. Please add MAIL_USERNAME and MAIL_PASSWORD (Gmail App Password) in backend .env.");
        }

        User user = userRepository.findByUsernameOrEmailWithOrg(id)
                .or(() -> userRepository.findByUsernameOrEmailWithOrg(id.toUpperCase()))
                .or(() -> userRepository.findByUsernameOrEmailWithOrg(id.toLowerCase()))
                .orElseThrow(() -> new IllegalArgumentException("No account found with that User Pin Number."));

        if (user.getEmail() == null || !user.getEmail().trim().equalsIgnoreCase(em)) {
            throw new IllegalArgumentException("Entered email does not match the registered email for this account.");
        }

        String userPin = (user instanceof Student s && s.getPin() != null && !s.getPin().isBlank())
                ? s.getPin()
                : user.getUsername();
        String fullName = (user.getFullName() != null && !user.getFullName().isBlank())
                ? user.getFullName()
                : userPin;

        String otp = String.format("%06d", secureRandom.nextInt(1_000_000));
        otpStore.put(user.getId(), new OtpEntry(otp, Instant.now().plusSeconds(OTP_TTL_SECONDS), 0));

        String subject = "PolyConnect SBTET — Password Reset OTP (" + userPin + ")";
        String body = "STATE BOARD OF TECHNICAL EDUCATION AND TRAINING, TELANGANA\n"
                + "PolyConnect Password Reset Verification\n\n"
                + "Name          : " + fullName + "\n"
                + "PIN / User ID : " + userPin + "\n"
                + "Your OTP      : " + otp + "\n\n"
                + "This OTP is valid for 10 minutes. Enter it on the portal to update your password.\n"
                + "If you did not request a password reset, please ignore this email.";

        boolean sent = emailService.sendEmailAndConfirmDelivery(user.getEmail().trim(), subject, body);
        if (!sent) {
            otpStore.remove(user.getId());
            throw new IllegalStateException("Unable to send OTP email right now. Please try again in a moment or verify mail relay connectivity.");
        }

        String masked = maskEmail(user.getEmail().trim());
        return Map.of(
                "success", true,
                "message", "OTP sent to " + masked,
                "maskedEmail", masked
        );
    }

    @Transactional
    public Map<String, Object> verifyOtpAndResetPassword(String identifier, String email, String enteredOtp, String newPassword) {
        String id = identifier != null ? identifier.trim() : "";
        String em = email != null ? email.trim() : "";
        String otp = enteredOtp != null ? enteredOtp.trim() : "";
        String pwd = newPassword != null ? newPassword : "";

        if (id.isEmpty() || em.isEmpty() || otp.isEmpty()) {
            throw new IllegalArgumentException("OTP is Invalid");
        }
        if (pwd.length() < 6) {
            throw new IllegalArgumentException("New password must be at least 6 characters long.");
        }

        User user = userRepository.findByUsernameOrEmailWithOrg(id)
                .or(() -> userRepository.findByUsernameOrEmailWithOrg(id.toUpperCase()))
                .or(() -> userRepository.findByUsernameOrEmailWithOrg(id.toLowerCase()))
                .orElseThrow(() -> new IllegalArgumentException("OTP is Invalid"));

        if (user.getEmail() == null || !user.getEmail().trim().equalsIgnoreCase(em)) {
            throw new IllegalArgumentException("OTP is Invalid");
        }

        OtpEntry entry = otpStore.get(user.getId());
        if (entry == null || Instant.now().isAfter(entry.expiresAt)) {
            otpStore.remove(user.getId());
            throw new IllegalArgumentException("OTP is Invalid");
        }

        boolean matched = MessageDigest.isEqual(
                entry.otp.getBytes(StandardCharsets.UTF_8),
                otp.getBytes(StandardCharsets.UTF_8)
        );
        if (!matched) {
            int nextAttempts = entry.attempts + 1;
            if (nextAttempts >= MAX_ATTEMPTS) {
                otpStore.remove(user.getId());
            } else {
                otpStore.put(user.getId(), new OtpEntry(entry.otp, entry.expiresAt, nextAttempts));
            }
            throw new IllegalArgumentException("OTP is Invalid");
        }

        otpStore.remove(user.getId());
        user.setPassword(passwordEncoder.encode(pwd));
        userRepository.save(user);
        customUserDetailsService.evictUserCache(user.getUsername(), user.getEmail());

        return Map.of(
                "success", true,
                "message", "Password updated successfully. Please login with your new password."
        );
    }

    private String maskEmail(String email) {
        int at = email.indexOf('@');
        if (at <= 1) return email;
        String local = email.substring(0, at);
        String domain = email.substring(at);
        int visible = Math.min(2, local.length());
        return local.substring(0, visible) + "***" + domain;
    }

    private record OtpEntry(String otp, Instant expiresAt, int attempts) {}
}
