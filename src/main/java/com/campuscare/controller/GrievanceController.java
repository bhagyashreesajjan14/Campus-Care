package com.campuscare.controller;

import com.campuscare.model.AppUser;
import com.campuscare.model.Attachment;
import com.campuscare.model.Grievance;
import com.campuscare.model.GrievanceType;
import com.campuscare.repository.AttachmentRepository;
import com.campuscare.repository.UserRepository;
import com.campuscare.service.FileStorageService;
import com.campuscare.service.GrievanceService;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.server.ResponseStatusException;

@Controller
public class GrievanceController {

    private final AttachmentRepository attachmentRepository;
    private final FileStorageService fileStorageService;
    private final UserRepository userRepository;
    private final GrievanceService grievanceService;

    public GrievanceController(AttachmentRepository attachmentRepository,
                               FileStorageService fileStorageService,
                               UserRepository userRepository,
                               GrievanceService grievanceService) {
        this.attachmentRepository = attachmentRepository;
        this.fileStorageService = fileStorageService;
        this.userRepository = userRepository;
        this.grievanceService = grievanceService;
    }

    /**
     * Securely serves the attachment (Image preview / PDF download) after verifying
     * role-based and confidentiality permissions.
     */
    @GetMapping("/attachments/{id}")
    @ResponseBody
    public ResponseEntity<Resource> getAttachment(@PathVariable Long id, Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Please log in to access this attachment.");
        }

        Attachment attachment = attachmentRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Attachment not found with ID #" + id));

        Grievance grievance = attachment.getGrievance();
        if (grievance == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Associated grievance could not be found.");
        }

        AppUser currentUser = userRepository.findByUsername(authentication.getName()).orElse(null);
        String currentFullName = currentUser != null ? currentUser.getName() : "";

        // Check if the current user is the accused administrator
        boolean isAccused = grievanceService.isAccused(grievance, authentication.getName(), currentFullName);
        if (isAccused) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied: The accused administrator cannot access complaint materials.");
        }

        boolean isSuperAdmin = authentication.getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals("ROLE_SUPER_ADMIN"));
        boolean isDeptAdmin = authentication.getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals("ROLE_DEPT_ADMIN"));
        boolean isReviewer = authentication.getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals("ROLE_INDEPENDENT_REVIEWER"));
        boolean isStudent = authentication.getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals("ROLE_STUDENT"));

        boolean authorized = false;

        // Confidential Administrative Grievance rules
        if (grievance.getGrievanceType() == GrievanceType.ADMINISTRATIVE) {
            // Ordinary admins (Super Admin and Dept Admin) must NEVER access confidential complaints
            if (isReviewer && !isAccused) {
                authorized = true;
            } else if (isStudent && grievance.getSubmittedBy() != null
                    && grievance.getSubmittedBy().equalsIgnoreCase(authentication.getName())) {
                authorized = true;
            }
        } else {
            // Ordinary College and Hostel Grievance rules
            if (isSuperAdmin) {
                authorized = true;
            } else if (isDeptAdmin) {
                if (currentUser != null) {
                    if (currentUser.getDepartment() != null && grievance.getDepartment() != null
                            && currentUser.getDepartment() == grievance.getDepartment()) {
                        authorized = true;
                    } else if (currentUser.getDepartment() != null && grievance.getAssignedDepartment() != null
                            && currentUser.getDepartment().name().equalsIgnoreCase(grievance.getAssignedDepartment())) {
                        authorized = true;
                    } else if (currentUser.getDepartment() == null) {
                        authorized = true;
                    }
                }
            } else if (isStudent) {
                if (grievance.getSubmittedBy() != null && grievance.getSubmittedBy().equalsIgnoreCase(authentication.getName())) {
                    authorized = true;
                }
            }
        }

        if (!authorized) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You do not have permission to view attachments for this ticket.");
        }

        Resource resource = fileStorageService.loadFileAsResource(attachment.getStoredFileName());

        String contentType = attachment.getFileType();
        if (contentType == null || contentType.isBlank()) {
            contentType = MediaType.APPLICATION_OCTET_STREAM_VALUE;
        }

        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(contentType))
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + attachment.getOriginalFileName() + "\"")
                .body(resource);
    }
}
