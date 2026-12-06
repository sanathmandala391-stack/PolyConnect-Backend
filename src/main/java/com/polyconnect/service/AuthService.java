package com.polyconnect.service;

import com.polyconnect.entity.*;
import com.polyconnect.exception.InvalidPinException;
import com.polyconnect.exception.ResourceNotFoundException;
import com.polyconnect.exception.UnauthorizedException;
import com.polyconnect.repository.*;
import com.polyconnect.security.JwtTokenProvider;
import com.polyconnect.security.UserPrincipal;
import com.polyconnect.validation.PinValidator;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

@Service
public class AuthService {

    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$");
    private static final List<UserStatus> ACTIVE_HOD_STATUSES = List.of(
        UserStatus.PENDING,
        UserStatus.APPROVED,
        UserStatus.SUSPENDED
    );

    private final UserRepository userRepository;
    private final StudentRepository studentRepository;
    private final HodRepository hodRepository;
    private final CollegeRepository collegeRepository;
    private final BranchRepository branchRepository;
    private final StudentApprovalRepository studentApprovalRepository;
    private final HodApprovalRepository hodApprovalRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenProvider tokenProvider;
    private final PinValidator pinValidator;

    public AuthService(
        UserRepository userRepository,
        StudentRepository studentRepository,
        HodRepository hodRepository,
        CollegeRepository collegeRepository,
        BranchRepository branchRepository,
        StudentApprovalRepository studentApprovalRepository,
        HodApprovalRepository hodApprovalRepository,
        PasswordEncoder passwordEncoder,
        JwtTokenProvider tokenProvider,
        PinValidator pinValidator
    ) {
        this.userRepository = userRepository;
        this.studentRepository = studentRepository;
        this.hodRepository = hodRepository;
        this.collegeRepository = collegeRepository;
        this.branchRepository = branchRepository;
        this.studentApprovalRepository = studentApprovalRepository;
        this.hodApprovalRepository = hodApprovalRepository;
        this.passwordEncoder = passwordEncoder;
        this.tokenProvider = tokenProvider;
        this.pinValidator = pinValidator;
    }

    @Transactional
    public Student registerStudent(Student studentInput, String collegeCode, String branchCode) {
        String normalizedCollegeCode = collegeCode != null ? collegeCode.trim() : "";
        String normalizedBranchCode = branchCode != null ? branchCode.trim().toUpperCase() : "";

        College college = collegeRepository.findByCode(normalizedCollegeCode)
            .orElseThrow(() -> new ResourceNotFoundException("College with code '" + normalizedCollegeCode + "' not found."));

        Branch branch = branchRepository.findByCode(normalizedBranchCode)
            .orElseThrow(() -> new ResourceNotFoundException("Branch with code '" + normalizedBranchCode + "' not found."));

        String normalizedPin = studentInput.getPin() != null ? studentInput.getPin().trim().toUpperCase() : "";
        String normalizedEmail = studentInput.getEmail() != null ? studentInput.getEmail().trim().toLowerCase() : "";
        String fullName = studentInput.getFullName() != null ? studentInput.getFullName().trim() : "";
        String phone = studentInput.getPhoneNumber() != null ? studentInput.getPhoneNumber().trim() : "";
        String rawPwd = studentInput.getRawPassword() != null ? studentInput.getRawPassword() : "";

        if (fullName.isEmpty()) {
            throw new InvalidPinException("Student full name is required.");
        }
        if (!EMAIL_PATTERN.matcher(normalizedEmail).matches()) {
            throw new InvalidPinException("Please provide a valid email address.");
        }
        if (rawPwd.length() < 6) {
            throw new InvalidPinException("Password must be at least 6 characters long.");
        }

        // Validate PIN format and match against selected college and branch
        pinValidator.validateMatchesRegistration(normalizedPin, college.getCode(), branch.getCode());

        // Strict one-time PIN registration enforcement (case-insensitive across users & students)
        if (userRepository.existsByUsernameIgnoreCase(normalizedPin) || studentRepository.existsByPinIgnoreCase(normalizedPin)) {
            throw new InvalidPinException("Student PIN '" + normalizedPin + "' is already registered. Each PIN can only be registered once.");
        }

        if (userRepository.existsByEmailIgnoreCase(normalizedEmail)) {
            throw new InvalidPinException("Email '" + normalizedEmail + "' is already in use.");
        }

        Student student = new Student();
        student.setUsername(normalizedPin);
        student.setPin(normalizedPin);
        student.setEmail(normalizedEmail);
        student.setPassword(passwordEncoder.encode(rawPwd));
        student.setFullName(fullName);
        student.setPhoneNumber(phone);
        student.setSchemeCode(studentInput.getSchemeCode() != null ? studentInput.getSchemeCode() : "C24");
        student.setCurrentSemester(studentInput.getCurrentSemester() != null ? studentInput.getCurrentSemester() : "1SEM");
        student.setAdmissionYear(studentInput.getAdmissionYear() != null ? studentInput.getAdmissionYear() : 2024);
        student.setCollege(college);
        student.setBranch(branch);
        student.setStatus(UserStatus.PENDING); // Pending HOD approval

        Student savedStudent = studentRepository.save(student);

        // Create approval request for the department HOD
        StudentApproval approval = new StudentApproval(savedStudent, college, branch);
        studentApprovalRepository.save(approval);

        return savedStudent;
    }

    @Transactional
    public Hod registerHod(Hod hodInput, String collegeCode, String branchCode) {
        String normalizedCollegeCode = collegeCode != null ? collegeCode.trim() : "";
        String normalizedBranchCode = branchCode != null ? branchCode.trim().toUpperCase() : "";

        College college = collegeRepository.findByCode(normalizedCollegeCode)
            .orElseThrow(() -> new ResourceNotFoundException("College with code '" + normalizedCollegeCode + "' not found."));

        Branch branch = branchRepository.findByCode(normalizedBranchCode)
            .orElseThrow(() -> new ResourceNotFoundException("Branch with code '" + normalizedBranchCode + "' not found."));

        String normalizedEmail = hodInput.getEmail() != null ? hodInput.getEmail().trim().toLowerCase() : "";
        String normalizedFacultyId = hodInput.getEmployeeId() != null ? hodInput.getEmployeeId().trim().toUpperCase() : "";
        String fullName = hodInput.getFullName() != null ? hodInput.getFullName().trim() : "";
        String phone = hodInput.getPhoneNumber() != null ? hodInput.getPhoneNumber().trim() : "";
        String rawPwd = hodInput.getRawPassword() != null ? hodInput.getRawPassword() : "";

        if (fullName.isEmpty()) {
            throw new InvalidPinException("HOD full name is required.");
        }
        if (normalizedFacultyId.isEmpty()) {
            throw new InvalidPinException("Faculty Unique ID is required.");
        }
        if (!EMAIL_PATTERN.matcher(normalizedEmail).matches()) {
            throw new InvalidPinException("Please provide a valid official email address.");
        }
        if (rawPwd.length() < 6) {
            throw new InvalidPinException("Password must be at least 6 characters long.");
        }

        // Enforce strict ONE HOD PER (College, Branch) uniqueness regardless of email
        Optional<Hod> existingBranchHod = hodRepository.findFirstByCollegeIdAndBranchIdAndStatusIn(
            college.getId(),
            branch.getId(),
            ACTIVE_HOD_STATUSES
        );
        if (existingBranchHod.isPresent()) {
            UserStatus status = existingBranchHod.get().getStatus();
            if (status == UserStatus.APPROVED) {
                throw new InvalidPinException(
                    "Registration blocked: An approved HOD already exists for " + college.getName() + " (" + branch.getCode() + "). Only one HOD is allowed per branch."
                );
            }
            if (status == UserStatus.PENDING) {
                throw new InvalidPinException(
                    "Registration blocked: An HOD registration for " + college.getName() + " (" + branch.getCode() + ") is already pending Admin approval. Only one HOD is allowed per branch."
                );
            }
            throw new InvalidPinException(
                "Registration blocked: An HOD account already exists for " + college.getName() + " (" + branch.getCode() + "). Only one HOD is allowed per branch."
            );
        }

        // Enforce unique Faculty Unique ID across active HOD accounts
        if (hodRepository.existsByEmployeeIdIgnoreCaseAndStatusIn(normalizedFacultyId, ACTIVE_HOD_STATUSES)) {
            throw new InvalidPinException("Faculty Unique ID '" + normalizedFacultyId + "' is already registered.");
        }

        if (userRepository.existsByUsernameIgnoreCase(normalizedEmail) || userRepository.existsByEmailIgnoreCase(normalizedEmail)) {
            throw new InvalidPinException("HOD with email '" + normalizedEmail + "' is already registered.");
        }

        Hod hod = new Hod();
        hod.setUsername(normalizedEmail);
        hod.setEmail(normalizedEmail);
        hod.setPassword(passwordEncoder.encode(rawPwd));
        hod.setFullName(fullName);
        hod.setPhoneNumber(phone);
        hod.setEmployeeId(normalizedFacultyId);
        hod.setQualification(hodInput.getQualification());
        hod.setExperienceYears(hodInput.getExperienceYears() != null ? hodInput.getExperienceYears() : 0);
        hod.setCollege(college);
        hod.setBranch(branch);
        hod.setStatus(UserStatus.PENDING); // Pending Admin approval

        Hod savedHod = hodRepository.save(hod);

        // Create approval request for Admin
        HodApproval approval = new HodApproval(savedHod, college, branch);
        hodApprovalRepository.save(approval);

        return savedHod;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> checkHodBranchAvailability(String collegeCode, String branchCode) {
        String normalizedCollegeCode = collegeCode != null ? collegeCode.trim() : "";
        String normalizedBranchCode = branchCode != null ? branchCode.trim().toUpperCase() : "";

        Optional<College> collegeOpt = collegeRepository.findByCode(normalizedCollegeCode);
        Optional<Branch> branchOpt = branchRepository.findByCode(normalizedBranchCode);
        if (collegeOpt.isEmpty() || branchOpt.isEmpty()) {
            return Map.of("available", true);
        }

        Optional<Hod> existing = hodRepository.findFirstByCollegeIdAndBranchIdAndStatusIn(
            collegeOpt.get().getId(),
            branchOpt.get().getId(),
            ACTIVE_HOD_STATUSES
        );
        if (existing.isEmpty()) {
            return Map.of("available", true);
        }

        UserStatus status = existing.get().getStatus();
        String msg = status == UserStatus.APPROVED
            ? "An approved HOD is already registered for " + collegeOpt.get().getName() + " (" + branchOpt.get().getCode() + "). Only one HOD is allowed per branch."
            : "An HOD registration for " + collegeOpt.get().getName() + " (" + branchOpt.get().getCode() + ") is already pending Admin approval. Only one HOD is allowed per branch.";
        return Map.of("available", false, "status", status.name(), "message", msg);
    }

    @Transactional(readOnly = true)
    public User login(String identifier, String rawPassword) {
        String trimmedId = identifier != null ? identifier.trim() : "";
        User user = userRepository.findByUsernameOrEmailWithOrg(trimmedId)
            .or(() -> userRepository.findByUsernameOrEmailWithOrg(trimmedId.toUpperCase()))
            .or(() -> userRepository.findByUsernameOrEmailWithOrg(trimmedId.toLowerCase()))
            .orElseThrow(() -> new UnauthorizedException("Invalid username/PIN or password."));

        if (!passwordEncoder.matches(rawPassword, user.getPassword())) {
            throw new UnauthorizedException("Invalid username/PIN or password.");
        }

        if (user.getStatus() == UserStatus.PENDING) {
            throw new UnauthorizedException("Your registration is currently PENDING approval from your institution.");
        }

        if (user.getStatus() == UserStatus.REJECTED) {
            throw new UnauthorizedException("Your registration was REJECTED. Please contact your college administrator.");
        }

        if (user.getStatus() == UserStatus.SUSPENDED) {
            throw new UnauthorizedException("Your account is SUSPENDED. Please contact your college administration.");
        }

        UserPrincipal principal = UserPrincipal.create(user);
        String token = tokenProvider.generateToken(principal);
        user.setToken(token);
        return user;
    }
}
