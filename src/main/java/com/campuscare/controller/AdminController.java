package com.campuscare.controller;

import com.campuscare.model.Grievance;
import com.campuscare.model.GrievanceStatus;
import com.campuscare.model.GrievanceType;
import com.campuscare.model.Priority;
import com.campuscare.model.UploadType;
import com.campuscare.repository.GrievanceRepository;
import com.campuscare.service.GrievanceService;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

import java.util.List;

@Controller
@RequestMapping("/admin")
public class AdminController {

    private final GrievanceRepository grievanceRepository;
    private final GrievanceService grievanceService;

    public AdminController(GrievanceRepository grievanceRepository, GrievanceService grievanceService) {
        this.grievanceRepository = grievanceRepository;
        this.grievanceService = grievanceService;
    }

    @GetMapping("/hostel/dashboard")
    public String hostelDashboard(Model model) {
        List<Grievance> tickets = grievanceService.getHostelGrievances();
        
        long total = tickets.size();
        long inProgress = tickets.stream().filter(g -> g.getStatus() == GrievanceStatus.IN_PROGRESS ||
                g.getStatus() == GrievanceStatus.ASSIGNED ||
                g.getStatus() == GrievanceStatus.ESCALATED).count();
        long resolved = tickets.stream().filter(g -> g.getStatus() == GrievanceStatus.RESOLVED).count();
        long unassessed = tickets.stream().filter(Grievance::isUnassessed).count();
        
        model.addAttribute("tickets", tickets);
        model.addAttribute("totalTickets", total);
        model.addAttribute("inProgressCount", inProgress);
        model.addAttribute("resolvedCount", resolved);
        model.addAttribute("unassessedCount", unassessed);
        
        return "admin-hostel-dashboard";
    }

    @GetMapping("/college/dashboard")
    public String collegeDashboard(Model model) {
        List<Grievance> tickets = grievanceService.getCollegeGrievances();
        
        long total = tickets.size();
        long inProgress = tickets.stream().filter(g -> g.getStatus() == GrievanceStatus.IN_PROGRESS ||
                g.getStatus() == GrievanceStatus.ASSIGNED ||
                g.getStatus() == GrievanceStatus.ESCALATED).count();
        long resolved = tickets.stream().filter(g -> g.getStatus() == GrievanceStatus.RESOLVED).count();
        long unassessed = tickets.stream().filter(Grievance::isUnassessed).count();
        
        model.addAttribute("tickets", tickets);
        model.addAttribute("totalTickets", total);
        model.addAttribute("inProgressCount", inProgress);
        model.addAttribute("resolvedCount", resolved);
        model.addAttribute("unassessedCount", unassessed);
        
        return "admin-college-dashboard";
    }

    /**
     * REQUIREMENT 2: Admin-controlled priority assignment.
     * College Admins manage ONLY College grievances; Hostel Admins manage ONLY Hostel grievances.
     */
    @PostMapping("/grievance/priority")
    public String assignOrChangePriority(
            @RequestParam Long id,
            @RequestParam Priority priority,
            @RequestParam String reason,
            @RequestParam String sourceDept,
            Authentication auth) {
        Grievance grievance = grievanceService.getGrievanceById(id);

        if ("HOSTEL".equalsIgnoreCase(sourceDept) && grievance.getGrievanceType() != GrievanceType.HOSTEL) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Hostel Admins can manage only Hostel grievances.");
        }
        if ("COLLEGE".equalsIgnoreCase(sourceDept) && grievance.getGrievanceType() != GrievanceType.COLLEGE) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "College Admins can manage only College grievances.");
        }
        if (grievance.getGrievanceType() == GrievanceType.ADMINISTRATIVE) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Administrative grievances cannot be managed by College/Hostel administrators.");
        }

        grievanceService.assignOrUpdatePriority(id, priority, reason, auth.getName());

        if ("HOSTEL".equalsIgnoreCase(sourceDept)) {
            return "redirect:/admin/hostel/dashboard?priorityUpdated";
        }
        return "redirect:/admin/college/dashboard?priorityUpdated";
    }

    @PostMapping("/grievance/update")
    public String updateGrievanceStatus(
            @RequestParam Long id, 
            @RequestParam String status, 
            @RequestParam String actionTakenRemarks,
            @RequestParam String sourceDept,
            @RequestParam(value = "attachment", required = false) MultipartFile attachment,
            @RequestParam(value = "file", required = false) MultipartFile file) {
        MultipartFile uploadFile = (attachment != null && !attachment.isEmpty()) ? attachment : file;
        grievanceService.updateStatusWithAttachment(id, status, actionTakenRemarks, uploadFile, UploadType.RESOLVER_PROOF);
        if ("HOSTEL".equalsIgnoreCase(sourceDept)) {
            return "redirect:/admin/hostel/dashboard?success";
        }
        return "redirect:/admin/college/dashboard?success";
    }
}
