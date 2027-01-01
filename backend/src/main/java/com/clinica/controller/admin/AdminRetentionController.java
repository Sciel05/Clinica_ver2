package com.clinica.controller.admin;

import com.clinica.dto.patient.ReasonRequest;
import com.clinica.dto.patient.RetentionResponse;
import com.clinica.security.AuthUser;
import com.clinica.service.patient.RetentionService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The second person of a disposal: ADMIN only, enforced here and in SecurityConfig. No patient names. */
@RestController
@RequestMapping("/api/admin")
@PreAuthorize("hasRole('ADMIN')")
public class AdminRetentionController {

    private final RetentionService service;

    public AdminRetentionController(RetentionService service) {
        this.service = service;
    }

    @GetMapping("/retention")
    public RetentionResponse overview(@AuthenticationPrincipal AuthUser caller) {
        return service.overview(caller);
    }

    @PostMapping("/retention/review")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void recordReview(@AuthenticationPrincipal AuthUser caller) {
        service.recordReview(caller);
    }

    @PostMapping("/disposal-requests/{id}/approve")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void approve(@AuthenticationPrincipal AuthUser caller, @PathVariable Long id) {
        service.approve(caller, id);
    }

    @PostMapping("/disposal-requests/{id}/reject")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void reject(@AuthenticationPrincipal AuthUser caller, @PathVariable Long id) {
        service.reject(caller, id);
    }

    @PostMapping("/legal-holds/{id}/release")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void releaseHold(@AuthenticationPrincipal AuthUser caller, @PathVariable Long id, @Valid @RequestBody ReasonRequest body) {
        service.releaseHold(caller, id, body.reason());
    }
}
