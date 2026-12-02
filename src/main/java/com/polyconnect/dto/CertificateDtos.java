package com.polyconnect.dto;

import com.polyconnect.entity.CertificateApplication;
import com.polyconnect.entity.CertificateStatus;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;

public final class CertificateDtos {

    private CertificateDtos() {}

    public record CertificateApplicationRequest(
        @NotBlank(message = "Certificate type is required")
        @Size(max = 60, message = "Certificate type must be under 60 characters")
        String certificateType,

        @NotBlank(message = "Purpose is required")
        @Size(max = 500, message = "Purpose must be under 500 characters")
        String purpose,

        @Size(max = 30, message = "Academic year must be under 30 characters")
        String academicYear,

        @Size(max = 20, message = "Semester must be under 20 characters")
        String semester,

        @Size(max = 1000, message = "Remarks must be under 1000 characters")
        String additionalRemarks
    ) {}

    public record HodCertificateActionRequest(
        CertificateStatus status,
        @Size(max = 500)
        String hodRemarks,
        @Size(max = 255)
        String collectionLocation
    ) {}

    public record CertificateApplicationResponse(
        Long id,
        String applicationNumber,
        Long studentId,
        String studentName,
        String studentPin,
        String studentEmail,
        Long collegeId,
        String collegeCode,
        String collegeName,
        Long branchId,
        String branchCode,
        String branchName,
        String certificateType,
        String purpose,
        String academicYear,
        String semester,
        String additionalRemarks,
        CertificateStatus status,
        LocalDateTime submittedAt,
        LocalDateTime forwardedToHodAt,
        String assignedHodName,
        boolean hodEmailNotified,
        LocalDateTime reviewedAt,
        LocalDateTime approvedAt,
        LocalDateTime readyAt,
        LocalDateTime collectedAt,
        LocalDateTime rejectedAt,
        String hodRemarks,
        String collectionLocation,
        String collectionMessage
    ) {
        public static CertificateApplicationResponse from(CertificateApplication c) {
            String collectionMsg = null;
            if (c.getStatus() == CertificateStatus.READY_FOR_COLLECTION || c.getStatus() == CertificateStatus.COLLECTED) {
                String loc = (c.getCollectionLocation() != null && !c.getCollectionLocation().isBlank())
                    ? c.getCollectionLocation()
                    : String.format("%s HOD Office / Academic Section, %s",
                        c.getBranch() != null ? c.getBranch().getName() : "Department",
                        c.getCollege() != null ? c.getCollege().getName() : "Your College");
                collectionMsg = String.format(
                    "Please collect your %s from your %s (Ref No: %s). Carry your College ID Card during working hours (10:30 AM - 5:00 PM).",
                    formatCertificateLabel(c.getCertificateType()),
                    loc,
                    c.getApplicationNumber()
                );
            }
            return new CertificateApplicationResponse(
                c.getId(),
                c.getApplicationNumber(),
                c.getStudent() != null ? c.getStudent().getId() : null,
                c.getStudent() != null ? c.getStudent().getFullName() : null,
                c.getStudent() != null ? c.getStudent().getPin() : null,
                c.getStudent() != null ? c.getStudent().getEmail() : null,
                c.getCollege() != null ? c.getCollege().getId() : null,
                c.getCollege() != null ? c.getCollege().getCode() : null,
                c.getCollege() != null ? c.getCollege().getName() : null,
                c.getBranch() != null ? c.getBranch().getId() : null,
                c.getBranch() != null ? c.getBranch().getCode() : null,
                c.getBranch() != null ? c.getBranch().getName() : null,
                c.getCertificateType(),
                c.getPurpose(),
                c.getAcademicYear(),
                c.getSemester(),
                c.getAdditionalRemarks(),
                c.getStatus(),
                c.getSubmittedAt(),
                c.getForwardedToHodAt(),
                c.getAssignedHodName(),
                c.getHodNotifiedEmail() != null && !c.getHodNotifiedEmail().isBlank(),
                c.getReviewedAt(),
                c.getApprovedAt(),
                c.getReadyAt(),
                c.getCollectedAt(),
                c.getRejectedAt(),
                c.getHodRemarks(),
                c.getCollectionLocation(),
                collectionMsg
            );
        }

        public static String formatCertificateLabel(String code) {
            if (code == null) return "Certificate";
            return switch (code.toUpperCase()) {
                case "BONAFIDE" -> "Bonafide / Study Certificate";
                case "CUSTODIAN" -> "Custodian Certificate";
                case "CONDUCT" -> "Study & Conduct Certificate";
                case "FEE_STRUCTURE" -> "Fee Structure Certificate";
                case "NO_OBJECTION" -> "No Objection Certificate (NOC)";
                case "MEDIUM_OF_INSTRUCTION" -> "Medium of Instruction Certificate";
                default -> code;
            };
        }
    }
}
