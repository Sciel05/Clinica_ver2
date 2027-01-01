package com.clinica.dto.patient;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * Records past the retention period, legal holds and disposal requests. patientName is null for an admin, who may not
 * see patient data.
 */
public record RetentionResponse(int years, List<DueRecord> due, List<Hold> holds, List<Disposal> requests,
                                Instant lastReviewedAt, boolean reviewDue) {

    public record DueRecord(Long patientId, String patientName, LocalDate lastConsultation) {}

    public record Hold(Long id, Long patientId, String patientName, String reason, String placedBy, Instant placedAt) {}

    public record Disposal(Long id, Long patientId, String patientName, LocalDate lastConsultation, String reason,
                           String status, String requestedBy, Instant requestedAt, String decidedBy, Instant decidedAt,
                           boolean canDecide) {}
}
