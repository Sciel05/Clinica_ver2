package com.clinica.controller.admin;

import com.clinica.dto.payment.ReversalRequestResponse;
import com.clinica.security.AuthUser;
import com.clinica.service.payment.ReversalService;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The second person of a void or refund: ADMIN only, enforced here and in SecurityConfig. */
@RestController
@RequestMapping("/api/admin/reversal-requests")
@PreAuthorize("hasRole('ADMIN')")
public class AdminReversalController {

    private final ReversalService service;

    public AdminReversalController(ReversalService service) {
        this.service = service;
    }

    @GetMapping
    public List<ReversalRequestResponse> list(@AuthenticationPrincipal AuthUser caller) {
        return service.list(caller);
    }

    @PostMapping("/{id}/approve")
    public ReversalRequestResponse approve(@AuthenticationPrincipal AuthUser caller, @PathVariable Long id) {
        return service.approve(caller, id);
    }

    @PostMapping("/{id}/reject")
    public ReversalRequestResponse reject(@AuthenticationPrincipal AuthUser caller, @PathVariable Long id) {
        return service.reject(caller, id);
    }
}
