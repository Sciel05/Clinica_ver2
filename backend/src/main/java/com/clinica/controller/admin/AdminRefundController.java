package com.clinica.controller.admin;

import com.clinica.dto.payment.RefundRequestResponse;
import com.clinica.security.AuthUser;
import com.clinica.service.payment.RefundService;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The second person of a refund: ADMIN only, enforced here and in SecurityConfig. */
@RestController
@RequestMapping("/api/admin/refund-requests")
@PreAuthorize("hasRole('ADMIN')")
public class AdminRefundController {

    private final RefundService service;

    public AdminRefundController(RefundService service) {
        this.service = service;
    }

    @GetMapping
    public List<RefundRequestResponse> list(@AuthenticationPrincipal AuthUser caller) {
        return service.list(caller);
    }

    @PostMapping("/{id}/approve")
    public RefundRequestResponse approve(@AuthenticationPrincipal AuthUser caller, @PathVariable Long id) {
        return service.approve(caller, id);
    }

    @PostMapping("/{id}/reject")
    public RefundRequestResponse reject(@AuthenticationPrincipal AuthUser caller, @PathVariable Long id) {
        return service.reject(caller, id);
    }
}
