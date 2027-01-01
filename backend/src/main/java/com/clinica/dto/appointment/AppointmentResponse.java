package com.clinica.dto.appointment;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;

/** ailment is null for a doctor when the visit no longer (or does not yet) open the patient's record. */
public record AppointmentResponse(
        Long id, PersonRef patient, PersonRef doctor,
        LocalDate appointmentDate, LocalTime startTime,
        String ailment,
        String status, String paymentMethod,
        String cancelReason, Instant cancelledAt) {

    public record PersonRef(Long id, String name) {
    }
}
