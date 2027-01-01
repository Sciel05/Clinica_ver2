package com.clinica.dto.payment;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;

public record PaymentResponse(
        Long id, Long appointmentId, BigDecimal amount,
        String method, String status, LocalDateTime paidAt,
        String receivedBy, String cardLast4, String approvalCode, String gcashReference,
        Integer installmentMonths,
        String gatewayName, String gatewayReference,
        String recordedBy, Instant reversedAt, String reversedBy, String reversalReason,
        String refundStatus) { // of the latest refund request: PENDING, APPROVED, REJECTED, or null
}
