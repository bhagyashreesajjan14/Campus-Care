package com.campuscare.controller;

import com.campuscare.model.AppUser;
import com.campuscare.model.Grievance;
import com.campuscare.model.GrievanceType;
import com.campuscare.model.Priority;
import com.campuscare.model.UploadType;
import com.campuscare.repository.UserRepository;
import com.campuscare.service.GrievanceService;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@Controller
@RequestMapping("/dept-admin")
public class DeptAdminController {

    private final GrievanceService grievanceService;
    private final UserRepository userRepository;

    public DeptAdminController(GrievanceService grievanceService, UserRepository userRepository) {
        this.grievanceService = grievanceService;
        this.userRepository = userRepository;
    }

    @GetMapping("/dashboard")
    public String dashboard(Model model, Authentication auth) {
        AppUser adminUser = userRepository.findByUsername(auth.getName()).orElseThrow();
        // Department admin dashboard excludes confidential Administrative Grievances
        model.addAttribute("grievances", grievanceService.getGrievancesForDeptAdmin(adminUser.getDepartment()));
        return "dept-admin-dashboard";
    }

    @PostMapping("/grievance/priority")
    public String assignPriority(
            @RequestParam Long id,
            @RequestParam Priority priority,
            @RequestParam String reason,
            Authentication auth) {
        Grievance grievance = grievanceService.getGrievanceById(id);
        if (grievance.getGrievanceType() == GrievanceType.ADMINISTRATIVE) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Administrative grievances cannot be managed by department administrators.");
        }
        grievanceService.assignOrUpdatePriority(id, priority, reason, auth.getName());
        return "redirect:/dept-admin/dashboard?priorityUpdated";
    }

    @PostMapping("/verify/{id}")
    public String markAwaitingVerification(
            @PathVariable Long id,
            @RequestParam String resolutionNotes,
            @RequestParam(value = "attachment", required = false) MultipartFile attachment,
            @RequestParam(value = "file", required = false) MultipartFile file) {
        MultipartFile uploadFile = (attachment != null && !attachment.isEmpty()) ? attachment : file;
        grievanceService.markAsAwaitingVerificationWithAttachment(id, resolutionNotes, uploadFile, UploadType.RESOLVER_PROOF);
        return "redirect:/dept-admin/dashboard?updated";
    }
}
