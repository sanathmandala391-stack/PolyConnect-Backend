package com.polyconnect.service;

import com.polyconnect.entity.HodApproval;
import com.polyconnect.entity.User;
import com.polyconnect.entity.UserStatus;
import com.polyconnect.exception.InvalidPinException;
import com.polyconnect.exception.ResourceNotFoundException;
import com.polyconnect.repository.HodApprovalRepository;
import com.polyconnect.repository.HodRepository;
import com.polyconnect.repository.UserRepository;
import com.polyconnect.security.CustomUserDetailsService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

@Service
public class HodApprovalService {

    private final HodApprovalRepository hodApprovalRepository;
    private final HodRepository hodRepository;
    private final UserRepository userRepository;
    private final CustomUserDetailsService userDetailsService;

    public HodApprovalService(
        HodApprovalRepository hodApprovalRepository,
        HodRepository hodRepository,
        UserRepository userRepository,
        CustomUserDetailsService userDetailsService
    ) {
        this.hodApprovalRepository = hodApprovalRepository;
        this.hodRepository = hodRepository;
        this.userRepository = userRepository;
        this.userDetailsService = userDetailsService;
    }

    @Transactional(readOnly = true)
    public List<HodApproval> getPendingHodApprovals() {
        return hodApprovalRepository.findByStatus(UserStatus.PENDING);
    }

    @Transactional
    public HodApproval decideHodApproval(Long approvalId, boolean approve, String reason, User adminUser) {
        HodApproval approval = hodApprovalRepository.findById(approvalId)
            .orElseThrow(() -> new ResourceNotFoundException("HOD Approval request #" + approvalId + " not found."));

        User hod = approval.getHod();
        if (approve && approval.getCollege() != null && approval.getBranch() != null) {
            boolean alreadyApprovedHodExists = hodRepository.existsOtherByCollegeIdAndBranchIdAndStatusIn(
                approval.getCollege().getId(),
                approval.getBranch().getId(),
                List.of(UserStatus.APPROVED),
                hod.getId()
            );
            if (alreadyApprovedHodExists) {
                throw new InvalidPinException(
                    "Another approved HOD already exists for " + approval.getCollege().getName()
                    + " (" + approval.getBranch().getCode() + ")."
                );
            }
        }

        UserStatus newStatus = approve ? UserStatus.APPROVED : UserStatus.REJECTED;
        approval.setStatus(newStatus);
        approval.setDecidedBy(adminUser);
        approval.setDecisionReason(reason);
        approval.setDecidedAt(LocalDateTime.now());

        // Update user status
        hod.setStatus(newStatus);
        userRepository.save(hod);
        userDetailsService.evictUserCache(hod.getUsername(), hod.getEmail());

        return hodApprovalRepository.save(approval);
    }
}
