package com.campuscare.service;

import com.campuscare.model.*;
import com.campuscare.repository.AttachmentRepository;
import com.campuscare.repository.GrievanceRepository;
import com.campuscare.repository.PriorityAuditLogRepository;
import com.campuscare.repository.ResolverRepository;
import com.campuscare.repository.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Collectors;

@Service
public class GrievanceService {

    private final GrievanceRepository grievanceRepository;
    private final EmailService emailService;
    private final NotificationService notificationService;
    private final ResolverRepository resolverRepository;
    private final FileStorageService fileStorageService;
    private final AttachmentRepository attachmentRepository;
    private final PriorityAuditLogRepository priorityAuditLogRepository;
    private final UserRepository userRepository;

    public GrievanceService(GrievanceRepository grievanceRepository,
                            EmailService emailService,
                            NotificationService notificationService,
                            ResolverRepository resolverRepository,
                            FileStorageService fileStorageService,
                            AttachmentRepository attachmentRepository,
                            PriorityAuditLogRepository priorityAuditLogRepository,
                            UserRepository userRepository) {
        this.grievanceRepository = grievanceRepository;
        this.emailService = emailService;
        this.notificationService = notificationService;
        this.resolverRepository = resolverRepository;
        this.fileStorageService = fileStorageService;
        this.attachmentRepository = attachmentRepository;
        this.priorityAuditLogRepository = priorityAuditLogRepository;
        this.userRepository = userRepository;
    }

    public List<Grievance> getGrievancesByStudent(String username) {
        return grievanceRepository.findBySubmittedBy(username);
    }

    public List<Grievance> getCollegeGrievances() {
        return grievanceRepository.findByAssignedDepartmentAndGrievanceType("COLLEGE", GrievanceType.COLLEGE);
    }

    public List<Grievance> getHostelGrievances() {
        return grievanceRepository.findByAssignedDepartmentAndGrievanceType("HOSTEL", GrievanceType.HOSTEL);
    }

    public List<Grievance> getGrievancesForDeptAdmin(Department department) {
        if (department == null) {
            return grievanceRepository.findByGrievanceTypeNot(GrievanceType.ADMINISTRATIVE);
        }
        return grievanceRepository.findByDepartmentAndGrievanceTypeNot(department, GrievanceType.ADMINISTRATIVE);
    }

    public List<Grievance> getGrievancesByDepartment(Department department) {
        return getGrievancesForDeptAdmin(department);
    }

    public List<Grievance> getGrievancesForSuperAdmin() {
        return grievanceRepository.findByGrievanceTypeNot(GrievanceType.ADMINISTRATIVE);
    }

    public List<Grievance> getAllGrievances() {
        return getGrievancesForSuperAdmin();
    }

    /**
     * Retrieves administrative grievances eligible for a specific independent reviewer.
     * Complaining against a reviewer automatically excludes them from viewing/investigating.
     */
    public List<Grievance> getAdministrativeGrievancesForReviewer(String reviewerUsername, String reviewerFullName) {
        List<Grievance> allAdminGrievances = grievanceRepository.findByGrievanceType(GrievanceType.ADMINISTRATIVE);
        return allAdminGrievances.stream()
                .filter(g -> !isAccused(g, reviewerUsername, reviewerFullName))
                .collect(Collectors.toList());
    }

    public boolean isAccused(Grievance g, String username, String fullName) {
        if (username != null && g.getAccusedAdminUsername() != null && g.getAccusedAdminUsername().equalsIgnoreCase(username)) {
            return true;
        }
        if (fullName != null && g.getAccusedAdminName() != null && g.getAccusedAdminName().trim().equalsIgnoreCase(fullName.trim())) {
            return true;
        }
        if (username != null && g.getAccusedAdminName() != null && g.getAccusedAdminName().trim().equalsIgnoreCase(username.trim())) {
            return true;
        }
        return false;
    }

    public Grievance getGrievanceById(Long id) {
        return grievanceRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Grievance not found with ID #" + id));
    }

    public List<PriorityAuditLog> getPriorityAuditLogs(Long grievanceId) {
        return priorityAuditLogRepository.findByGrievanceIdOrderByChangedAtDesc(grievanceId);
    }

    @Transactional
    public Grievance submitGrievance(Grievance grievance, String username) {
        grievance.setSubmittedBy(username);
        grievance.setStatus(GrievanceStatus.PENDING);
        grievance.setEscalated(false);
        grievance.setCreatedAt(LocalDateTime.now());
        grievance.setUpdatedAt(LocalDateTime.now());

        // REQUIREMENT 1: Students must NOT be able to assign priority.
        // Newly submitted grievances remain UNASSESSED until authorized admin assigns priority.
        // Do NOT automatically assign MEDIUM or any priority!
        grievance.setPriority(null);
        grievance.setSlaDeadline(null);

        // Department Routing
        if (grievance.getGrievanceType() != null) {
            if (grievance.getGrievanceType() == GrievanceType.HOSTEL) {
                grievance.setAssignedDepartment("HOSTEL");
                if (grievance.getDepartment() == null) {
                    grievance.setDepartment(Department.HOSTEL);
                }
            } else if (grievance.getGrievanceType() == GrievanceType.COLLEGE) {
                grievance.setAssignedDepartment("COLLEGE");
                if (grievance.getDepartment() == null) {
                    grievance.setDepartment(Department.ACADEMICS);
                }
            } else if (grievance.getGrievanceType() == GrievanceType.ADMINISTRATIVE) {
                grievance.setAssignedDepartment("ADMINISTRATION");
                if (grievance.getAdministrativeDepartment() == null || grievance.getAdministrativeDepartment().isBlank()) {
                    grievance.setAdministrativeDepartment("General Administration");
                }
            }
        }

        Grievance savedGrievance = grievanceRepository.save(grievance);

        // Notifications
        if (savedGrievance.getGrievanceType() == GrievanceType.ADMINISTRATIVE) {
            // Route confidential notification to Independent Reviewers
            List<AppUser> reviewers = userRepository.findAll().stream()
                    .filter(u -> "ROLE_INDEPENDENT_REVIEWER".equalsIgnoreCase(u.getRole()))
                    .filter(u -> !isAccused(savedGrievance, u.getUsername(), u.getName()))
                    .toList();
            for (AppUser rev : reviewers) {
                if (rev.getEmail() != null && !rev.getEmail().isBlank()) {
                    emailService.sendAdministrativeGrievanceAlert(rev.getEmail(), savedGrievance);
                }
            }
        } else {
            // Ordinary resolver alert
            Resolver resolver = resolverRepository.findFirstByDepartmentAndActiveTrue(savedGrievance.getAssignedDepartment());
            if (resolver != null) {
                emailService.sendResolverAlert(resolver.getEmail(), savedGrievance);
                notificationService.notifyAdmin(resolver.getPhoneNo(),
                        "URGENT: New Grievance #" + savedGrievance.getId() + " filed. Priority pending review.");
            }
        }

        // Receipt to Student
        if (savedGrievance.getEmail() != null) {
            emailService.sendTicketCreationReceipt(savedGrievance.getEmail(), savedGrievance.getId(),
                    savedGrievance.getTitle(), savedGrievance.getAssignedDepartment());
        }

        return savedGrievance;
    }

    @Transactional
    public Grievance submitGrievanceWithAttachment(Grievance grievance, String username, MultipartFile file, UploadType uploadType) {
        Grievance saved = submitGrievance(grievance, username);
        if (file != null && !file.isEmpty()) {
            Attachment attachment = fileStorageService.saveFile(file, uploadType != null ? uploadType : UploadType.STUDENT_EVIDENCE, saved);
            if (attachment != null) {
                saved.addAttachment(attachment);
            }
        }
        return saved;
    }

    @Transactional
    public Grievance submitGrievanceWithFile(Grievance grievance, String username, MultipartFile file) {
        return submitGrievanceWithAttachment(grievance, username, file, UploadType.STUDENT_EVIDENCE);
    }

    /**
     * REQUIREMENT 2 & 3: Admin-controlled priority assignment and SLA calculation.
     * Preserves: Critical=24h, High=2d, Medium=5d, Low=7d.
     * Uses original submission timestamp (createdAt) to compute deadline.
     * Records mandatory reason, administrator, and timestamp in PriorityAuditLog.
     */
    @Transactional
    public Grievance assignOrUpdatePriority(Long id, Priority newPriority, String reason, String adminUsername) {
        if (newPriority == null) {
            throw new IllegalArgumentException("Priority must be selected (LOW, MEDIUM, HIGH, or CRITICAL).");
        }
        if (reason == null || reason.trim().isEmpty()) {
            throw new IllegalArgumentException("A mandatory reason must be provided for priority assignment or changes.");
        }

        Grievance grievance = getGrievanceById(id);
        Priority oldPriority = grievance.getPriority();

        grievance.setPriority(newPriority);
        grievance.recalculateSlaDeadline(); // Recalculates using createdAt
        grievance.setUpdatedAt(LocalDateTime.now());

        String auditNote = "[PRIORITY UPDATE] Priority set from " + (oldPriority != null ? oldPriority : "UNASSESSED")
                + " to " + newPriority + " by " + adminUsername + ". Reason: " + reason.trim();
        grievance.appendResolutionNote(auditNote);

        Grievance saved = grievanceRepository.save(grievance);

        PriorityAuditLog auditLog = new PriorityAuditLog(
                saved, oldPriority, newPriority, adminUsername, reason.trim(), LocalDateTime.now()
        );
        priorityAuditLogRepository.save(auditLog);

        return saved;
    }

    @Transactional
    public Grievance updateAdministrativeWorkflow(Long id, String newStatusStr, String studentUpdates,
                                                  String newInvestigationNotes, MultipartFile proofFile,
                                                  String reviewerUsername) {
        Grievance grievance = getGrievanceById(id);
        if (grievance.getGrievanceType() != GrievanceType.ADMINISTRATIVE) {
            throw new IllegalStateException("Only Administrative Grievances can be updated through the independent reviewer workflow.");
        }

        if (newStatusStr != null && !newStatusStr.isBlank()) {
            try {
                GrievanceStatus newStatus = GrievanceStatus.valueOf(newStatusStr.toUpperCase().trim());
                grievance.setStatus(newStatus);
                if (newStatus == GrievanceStatus.RESOLVED && grievance.getResolvedAt() == null) {
                    grievance.setResolvedAt(LocalDateTime.now());
                }
            } catch (IllegalArgumentException ignored) {
            }
        }

        if (studentUpdates != null && !studentUpdates.trim().isEmpty()) {
            grievance.setStudentUpdateNotes(studentUpdates.trim());
            grievance.setActionTakenRemarks(studentUpdates.trim());
        }

        if (newInvestigationNotes != null && !newInvestigationNotes.trim().isEmpty()) {
            String timestamp = LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
            String noteEntry = "[" + timestamp + " - " + reviewerUsername + "]: " + newInvestigationNotes.trim();
            if (grievance.getInvestigationNotes() == null || grievance.getInvestigationNotes().isBlank()) {
                grievance.setInvestigationNotes(noteEntry);
            } else {
                grievance.setInvestigationNotes(grievance.getInvestigationNotes() + "\n" + noteEntry);
            }
        }

        grievance.setAssignedReviewer(reviewerUsername);
        grievance.setUpdatedAt(LocalDateTime.now());

        if (proofFile != null && !proofFile.isEmpty()) {
            Attachment attachment = fileStorageService.saveFile(proofFile, UploadType.RESOLVER_PROOF, grievance);
            if (attachment != null) {
                grievance.addAttachment(attachment);
            }
        }

        Grievance saved = grievanceRepository.save(grievance);

        if (saved.getStatus() == GrievanceStatus.RESOLVED && saved.getEmail() != null) {
            emailService.sendResolutionNotification(saved.getEmail(), saved.getId(), saved.getTitle(),
                    saved.getStudentUpdateNotes() != null ? saved.getStudentUpdateNotes() : "Administrative complaint addressed and resolved by Independent Review.");
        }

        return saved;
    }

    @Transactional
    public Grievance markAsAwaitingVerification(Long id, String resolutionNotes) {
        Grievance grievance = getGrievanceById(id);
        grievance.setStatus(GrievanceStatus.AWAITING_VERIFICATION);
        grievance.setResolutionNotes(resolutionNotes);
        grievance.setUpdatedAt(LocalDateTime.now());
        return grievanceRepository.save(grievance);
    }

    @Transactional
    public Grievance markAsAwaitingVerificationWithAttachment(Long id, String resolutionNotes, MultipartFile file, UploadType uploadType) {
        Grievance grievance = markAsAwaitingVerification(id, resolutionNotes);
        if (file != null && !file.isEmpty()) {
            Attachment attachment = fileStorageService.saveFile(file, uploadType != null ? uploadType : UploadType.RESOLVER_PROOF, grievance);
            if (attachment != null) {
                grievance.addAttachment(attachment);
            }
        }
        return grievance;
    }

    @Transactional
    public Grievance markAsAwaitingVerificationWithFile(Long id, String resolutionNotes, MultipartFile file) {
        return markAsAwaitingVerificationWithAttachment(id, resolutionNotes, file, UploadType.RESOLVER_PROOF);
    }

    @Transactional
    public Grievance resolveGrievance(Long id) {
        return updateStatus(id, "RESOLVED", "Issue successfully resolved by administration.");
    }

    @Transactional
    public Grievance updateStatus(Long id, String newStatus, String actionRemarks) {
        return updateStatusWithAttachment(id, newStatus, actionRemarks, null, UploadType.RESOLVER_PROOF);
    }

    @Transactional
    public Grievance updateStatusWithAttachment(Long id, String newStatus, String actionRemarks, MultipartFile file, UploadType uploadType) {
        Grievance grievance = getGrievanceById(id);

        try {
            grievance.setStatus(GrievanceStatus.valueOf(newStatus.toUpperCase()));
        } catch (IllegalArgumentException ignored) {
        }

        grievance.setActionTakenRemarks(actionRemarks);
        grievance.setUpdatedAt(LocalDateTime.now());

        if (grievance.getStatus() == GrievanceStatus.RESOLVED && grievance.getResolvedAt() == null) {
            grievance.setResolvedAt(LocalDateTime.now());
        }

        if (file != null && !file.isEmpty()) {
            Attachment attachment = fileStorageService.saveFile(file, uploadType != null ? uploadType : UploadType.RESOLVER_PROOF, grievance);
            if (attachment != null) {
                grievance.addAttachment(attachment);
            }
        }

        Grievance savedGrievance = grievanceRepository.save(grievance);

        if (savedGrievance.getStatus() == GrievanceStatus.RESOLVED && savedGrievance.getEmail() != null) {
            emailService.sendResolutionNotification(savedGrievance.getEmail(), savedGrievance.getId(),
                    savedGrievance.getTitle(), actionRemarks);
        }

        return savedGrievance;
    }

    @Transactional
    public Grievance reopenGrievance(Long id, String feedback) {
        Grievance grievance = getGrievanceById(id);
        grievance.setStatus(GrievanceStatus.IN_PROGRESS);
        String currentNotes = grievance.getResolutionNotes() != null ? grievance.getResolutionNotes() : "";
        grievance.setResolutionNotes(currentNotes + "\n[REOPENED BY STUDENT]: " + feedback);
        grievance.setUpdatedAt(LocalDateTime.now());
        return grievanceRepository.save(grievance);
    }
}
