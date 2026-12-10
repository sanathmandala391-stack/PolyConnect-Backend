package com.polyconnect.service;

import com.polyconnect.entity.Student;
import com.polyconnect.repository.UserRepository;
import com.polyconnect.security.CustomUserDetailsService;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PasswordResetServiceTest {

    @Test
    void sendsPinNameAndOtpThenResetsOrRejectsInvalidOtp() {
        UserRepository userRepo = mock(UserRepository.class);
        EmailService emailService = mock(EmailService.class);
        CustomUserDetailsService uds = mock(CustomUserDetailsService.class);
        BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

        Student student = new Student();
        student.setId(42L);
        student.setUsername("24047-CS-023");
        student.setPin("24047-CS-023");
        student.setFullName("MANDALA SANATH KUMAR");
        student.setEmail("sanath@example.com");
        student.setPassword(encoder.encode("OldPass@123"));

        when(emailService.isEmailConfigured()).thenReturn(true);
        when(userRepo.findByUsernameOrEmailWithOrg("24047-CS-023")).thenReturn(Optional.of(student));
        when(emailService.sendEmailAndConfirmDelivery(eq("sanath@example.com"), anyString(), anyString())).thenReturn(true);

        PasswordResetService service = new PasswordResetService(userRepo, encoder, emailService, uds);
        Map<String, Object> sendRes = service.requestPasswordResetOtp("24047-CS-023", "sanath@example.com");
        assertEquals(true, sendRes.get("success"));

        var bodyCaptor = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(emailService).sendEmailAndConfirmDelivery(eq("sanath@example.com"), anyString(), bodyCaptor.capture());
        String emailBody = bodyCaptor.getValue();
        assertTrue(emailBody.contains("MANDALA SANATH KUMAR"));
        assertTrue(emailBody.contains("24047-CS-023"));

        String otpLine = emailBody.lines()
                .filter(l -> l.contains("Your OTP"))
                .findFirst()
                .orElseThrow();
        String otp = otpLine.replaceAll("\\D+", "");
        assertEquals(6, otp.length());

        // Invalid OTP must raise "OTP is Invalid"
        IllegalArgumentException invalidEx = assertThrows(
                IllegalArgumentException.class,
                () -> service.verifyOtpAndResetPassword("24047-CS-023", "sanath@example.com", "000000", "NewPass@123")
        );
        assertEquals("OTP is Invalid", invalidEx.getMessage());

        // Matching OTP updates password cleanly and evicts auth cache
        Map<String, Object> resetRes = service.verifyOtpAndResetPassword(
                "24047-CS-023", "sanath@example.com", otp, "NewPass@123"
        );
        assertEquals(true, resetRes.get("success"));
        assertTrue(encoder.matches("NewPass@123", student.getPassword()));
        verify(userRepo).save(student);
        verify(uds).evictUserCache("24047-CS-023", "sanath@example.com");
    }
}
