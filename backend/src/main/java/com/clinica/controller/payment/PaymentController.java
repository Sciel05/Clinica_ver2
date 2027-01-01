package com.clinica.controller.payment;

import com.clinica.dto.payment.PaymentRequest;
import com.clinica.dto.payment.PaymentResponse;
import com.clinica.dto.payment.RefundRequestBody;
import com.clinica.dto.payment.RefundRequestResponse;
import com.clinica.dto.payment.ReversePaymentRequest;
import com.clinica.security.AuthUser;
import com.clinica.service.payment.PaymentService;
import com.clinica.service.payment.RefundService;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Note the mapping: POST /api/appointments/{id}/payment lives here, not on
 * AppointmentController — it's a payment-domain operation even though the
 * URL is nested under appointments (matches docs/API_CONTRACT.md).
 */
@RestController
public class PaymentController {

    private final PaymentService paymentService;
    private final RefundService refundService;

    public PaymentController(PaymentService paymentService, RefundService refundService) {
        this.refundService = refundService;
        this.paymentService = paymentService;
    }

    @PostMapping("/api/appointments/{id}/payment")
    @PreAuthorize("hasRole('RECEPTIONIST')")
    public ResponseEntity<PaymentResponse> recordPayment(
            @AuthenticationPrincipal AuthUser caller, @PathVariable("id") Long appointmentId, @Valid @RequestBody PaymentRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(paymentService.recordPayment(caller, appointmentId, request));
    }

    /** Voids a payment, which stays on record. A refund needs a request and a second person's approval. */
    @PostMapping("/api/payments/{id}/reverse")
    @PreAuthorize("hasRole('RECEPTIONIST')")
    public PaymentResponse reversePayment(@AuthenticationPrincipal AuthUser caller, @PathVariable Long id,
                                          @Valid @RequestBody ReversePaymentRequest request) {
        return paymentService.reversePayment(caller, id, request);
    }

    @PostMapping("/api/payments/{id}/refund-requests")
    @PreAuthorize("hasRole('RECEPTIONIST')")
    public ResponseEntity<RefundRequestResponse> requestRefund(@AuthenticationPrincipal AuthUser caller, @PathVariable Long id,
                                                               @Valid @RequestBody RefundRequestBody body) {
        return ResponseEntity.status(HttpStatus.CREATED).body(refundService.request(caller, id, body.reason()));
    }

    @GetMapping("/api/payments")
    @PreAuthorize("hasRole('RECEPTIONIST')")
    public List<PaymentResponse> getAllPayments() {
        return paymentService.getAllPayments();
    }
}
