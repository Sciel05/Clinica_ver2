package com.clinica.dto.payment;

import java.math.BigDecimal;
import java.time.Instant;

/** What an admin needs to decide a void or refund. No patient, doctor or visit details: an admin may not see clinical data. */
public record ReversalRequestResponse(
        Long id, Long paymentId, Long appointmentId, BigDecimal amount, String method,
        String type, String reason, String status, String recordedBy, String requestedBy, Instant requestedAt,
        String decidedBy, Instant decidedAt,
        boolean canDecide) { // for the screen only; the decision itself checks again
}
