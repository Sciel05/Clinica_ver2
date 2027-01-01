package com.clinica.controller.patient;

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

/** The front desk's part of record retention: see the list, ask for disposal, place a legal hold. */
@RestController
@RequestMapping("/api")
@PreAuthorize("hasRole('RECEPTIONIST')")
public class RetentionController {

    private final RetentionService service;

    public RetentionController(RetentionService service) {
        this.service = service;
    }

    @GetMapping("/retention")
    public RetentionResponse overview(@AuthenticationPrincipal AuthUser caller) {
        return service.overview(caller);
    }

    @PostMapping("/patients/{id}/disposal-requests")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void requestDisposal(@AuthenticationPrincipal AuthUser caller, @PathVariable Long id, @Valid @RequestBody ReasonRequest body) {
        service.requestDisposal(caller, id, body.reason());
    }

    @PostMapping("/patients/{id}/legal-hold")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void placeHold(@AuthenticationPrincipal AuthUser caller, @PathVariable Long id, @Valid @RequestBody ReasonRequest body) {
        service.placeHold(caller, id, body.reason());
    }
}
