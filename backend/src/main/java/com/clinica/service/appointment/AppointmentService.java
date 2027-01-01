package com.clinica.service.appointment;

import com.clinica.config.ClinicTime;
import com.clinica.dto.appointment.AppointmentRequest;
import com.clinica.dto.appointment.AppointmentResponse;
import com.clinica.exception.InvalidRecordDataException;
import com.clinica.exception.ResourceInUseException;
import com.clinica.exception.ResourceNotFoundException;
import com.clinica.exception.SlotUnavailableException;
import com.clinica.dto.appointment.DoctorAvailability;
import com.clinica.model.appointment.Appointment;
import com.clinica.model.appointment.AppointmentStatus;
import com.clinica.model.doctor.Doctor;
import com.clinica.model.patient.Patient;
import com.clinica.model.audit.AuditOutcome;
import com.clinica.model.user.Role;
import com.clinica.repository.appointment.AppointmentRepository;
import com.clinica.repository.doctor.DoctorRepository;
import com.clinica.repository.patient.PatientRepository;
import com.clinica.security.AuthUser;
import com.clinica.service.access.CareLink;
import com.clinica.service.audit.Actor;
import com.clinica.service.audit.AuditService;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

@Service
@Transactional
public class AppointmentService {

    /** A visit cancelled this soon after booking is flagged in the audit log: it may have been made only to open a record. */
    private static final Duration SOON = Duration.ofMinutes(60);

    private final AvailabilityService availabilityService;
    private final AppointmentRepository appointmentRepository;
    private final PatientRepository patientRepository;
    private final DoctorRepository doctorRepository;
    private final CareLink careLink;
    private final AuditService audit;
    private final ClinicTime time;

    public AppointmentService(AvailabilityService availabilityService,
                              AppointmentRepository appointmentRepository,
                              PatientRepository patientRepository,
                              DoctorRepository doctorRepository,
                              CareLink careLink,
                              AuditService audit,
                              ClinicTime time) {
        this.time = time;
        this.availabilityService = availabilityService;
        this.appointmentRepository = appointmentRepository;
        this.patientRepository = patientRepository;
        this.doctorRepository = doctorRepository;
        this.careLink = careLink;
        this.audit = audit;
    }

    public List<DoctorAvailability> viewAvailability(LocalDate date) {
        List<DoctorAvailability> result = availabilityService.getAvailableDoctors(date);
        audit.record("AVAILABILITY_VIEWED", AuditOutcome.SUCCESS, Actor.current(), null, null,
                Map.of("date", date.toString()));
        return result;
    }

    // Per API_CONTRACT.md: POST /appointments → 201 + Appointment, 400 invalid, 409 slot taken
    public AppointmentResponse bookAppointment(AppointmentRequest request) {
        // Validate date is not in the past
        if (request.appointmentDate().isBefore(time.today())) {
            throw new InvalidRecordDataException("Appointment date cannot be in the past.");
        }

        // Validate patient exists
        Patient patient = patientRepository.findByIdForUpdate(request.patientId())
                .orElseThrow(() -> new ResourceNotFoundException("Patient not found"));
        if (patient.isArchived()) {
            throw new InvalidRecordDataException("This patient is archived. Restore the patient before booking.");
        }

        // Validate doctor exists
        Doctor doctor = doctorRepository.findById(request.doctorId())
                .orElseThrow(() -> new ResourceNotFoundException("Doctor not found"));

        // Edge case: A doctor cannot be both attending doctor and patient in the same appointment
        if (patient.getName().trim().equalsIgnoreCase(doctor.getName().trim())
                && patient.getContact().trim().equalsIgnoreCase(doctor.getContact().trim())) {
            throw new InvalidRecordDataException("A doctor cannot book an appointment with themselves.");
        }

        // Validate the requested time falls within the doctor's schedule for that day
        boolean withinSchedule = doctor.getSchedule().stream().anyMatch(block ->
                block.getDayOfWeek().equals(request.appointmentDate().getDayOfWeek())
                && !request.startTime().isBefore(block.getStartTime())
                && request.startTime().plusMinutes(30).compareTo(block.getEndTime()) <= 0
        );
        if (!withinSchedule) {
            throw new InvalidRecordDataException("Requested time is outside the doctor's schedule.");
        }

        // Re-check the slot is still open right before saving (400 → 409 per contract)
        if (!availabilityService.isSlotOpen(doctor, request.appointmentDate(), request.startTime())) {
            throw new SlotUnavailableException("This time slot is already booked.");
        }

        // Prevent the same patient from being double-booked at the same date + time
        if (appointmentRepository.existsByPatientIdAndAppointmentDateAndStartTimeAndStatusNot(
                request.patientId(), request.appointmentDate(), request.startTime(), AppointmentStatus.CANCELLED)) {
            throw new SlotUnavailableException("Patient already has an appointment at this date and time.");
        }

        // The visit reason updates the patient's current ailment and is kept on the appointment, where the doctor
        // reads it. Booking never writes to the medical history: that is the doctor's record alone.
        boolean ailmentChanged = request.ailment() != null && !request.ailment().trim().isEmpty()
                && !request.ailment().trim().equals(patient.getAilment());
        if (ailmentChanged) {
            patient.setAilment(request.ailment().trim());
            patientRepository.save(patient);
        }

        Appointment appointment = new Appointment();
        appointment.setPatient(patient);
        appointment.setDoctor(doctor);
        appointment.setAppointmentDate(request.appointmentDate());
        appointment.setStartTime(request.startTime());
        appointment.setStatus(AppointmentStatus.SCHEDULED);
        appointment.setCreatedAt(time.instant());
        if (request.paymentMethod() == null) {
            throw new InvalidRecordDataException("Payment method is required when booking an appointment.");
        }
        appointment.setPaymentMethod(request.paymentMethod());
        appointment.setAilment(request.ailment() != null && !request.ailment().trim().isEmpty() ? request.ailment().trim() : "General Consultation");

        Appointment saved = appointmentRepository.save(appointment);
        // Ids only: a booking followed by that doctor opening the record is what makes odd linking visible.
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("patientId", patient.getId());
        details.put("doctorId", doctor.getId());
        if (ailmentChanged) details.put("patientFields", List.of("ailment")); // which field changed, never its text
        audit.record("APPOINTMENT_BOOKED", AuditOutcome.SUCCESS, Actor.current(), "APPOINTMENT",
                saved.getId().toString(), details);
        return toResponse(saved);
    }

    // Front desk sees every appointment; a doctor sees only their own, with the visit reason only while that visit
    // opens the patient's record.
    public List<AppointmentResponse> getAppointments(AuthUser caller) {
        boolean own = caller.role() == Role.DOCTOR;
        List<Appointment> rows = own
                ? appointmentRepository.findByDoctorId(careLink.requireDoctorId(caller))
                : appointmentRepository.findAll();
        audit.record("APPOINTMENT_LIST_VIEWED", AuditOutcome.SUCCESS, Actor.of(caller), null, null,
                Map.of("count", rows.size(), "scope", own ? "own" : "all"));
        return rows.stream().map(a -> toResponse(a, !own || careLink.opensRecord(a))).toList();
    }

    // PATCH /appointments/{id}/complete → marks appointment as COMPLETED, enabling payment recording
    // Front desk: any appointment. Doctor: only their own, and another doctor's id reads as a 403, not a 404.
    public AppointmentResponse completeAppointment(AuthUser caller, Long appointmentId) {
        Appointment appointment = load(appointmentId);
        if (caller.role() == Role.DOCTOR
                && !appointment.getDoctor().getId().equals(careLink.requireDoctorId(caller))) {
            throw new AccessDeniedException("You do not have permission to perform this action.");
        }
        if (appointment.getStatus() == AppointmentStatus.COMPLETED) {
            throw new InvalidRecordDataException("Appointment is already marked as completed.");
        }
        if (appointment.getStatus() == AppointmentStatus.PAID) {
            throw new InvalidRecordDataException("A paid appointment cannot be marked as completed again.");
        }
        if (appointment.getStatus() == AppointmentStatus.CANCELLED) {
            throw new InvalidRecordDataException("A cancelled appointment cannot be marked as completed.");
        }
        if (LocalDateTime.of(appointment.getAppointmentDate(), appointment.getStartTime()).isAfter(time.now())) {
            throw new InvalidRecordDataException("This visit has not started yet, so it cannot be marked as completed.");
        }
        appointment.setStatus(AppointmentStatus.COMPLETED);
        AppointmentResponse response = toResponse(appointmentRepository.save(appointment));
        audit.record("APPOINTMENT_COMPLETED", AuditOutcome.SUCCESS, Actor.of(caller), "APPOINTMENT",
                appointmentId.toString(), null);
        return response;
    }

    // PATCH /appointments/{id}/cancel → the visit stays on record as CANCELLED and its slot opens again
    public AppointmentResponse cancelAppointment(AuthUser caller, Long appointmentId, String reason) {
        Appointment appointment = load(appointmentId);
        AppointmentStatus prior = appointment.getStatus();
        if (prior == AppointmentStatus.CANCELLED) {
            throw new InvalidRecordDataException("Appointment is already cancelled.");
        }
        if (prior == AppointmentStatus.PAID) {
            throw new ResourceInUseException("The payment must be voided or refunded, with an administrator's approval, before cancelling this appointment.");
        }
        Instant now = time.instant();
        appointment.cancel(caller.id(), now, reason.trim());

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("priorStatus", prior.name());
        details.put("patientId", appointment.getPatient().getId());
        details.put("doctorId", appointment.getDoctor().getId());
        if (appointment.getCreatedAt() != null) {
            Duration sinceBooking = Duration.between(appointment.getCreatedAt(), now);
            details.put("minutesAfterBooking", sinceBooking.toMinutes());
            details.put("soonAfterBooking", sinceBooking.compareTo(SOON) < 0);
        }
        audit.record("APPOINTMENT_CANCELLED", AuditOutcome.SUCCESS, Actor.of(caller), "APPOINTMENT",
                appointmentId.toString(), details); // the reason is free text, so it stays out of the log
        return toResponse(appointment);
    }

    private Appointment load(Long id) {
        return appointmentRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException("Appointment not found"));
    }

    private AppointmentResponse toResponse(Appointment appointment) {
        return toResponse(appointment, true);
    }

    private AppointmentResponse toResponse(Appointment appointment, boolean withAilment) {
        return new AppointmentResponse(
                appointment.getId(),
                new AppointmentResponse.PersonRef(
                        appointment.getPatient().getId(),
                        appointment.getPatient().getName()
                ),
                new AppointmentResponse.PersonRef(
                        appointment.getDoctor().getId(),
                        appointment.getDoctor().getName()
                ),
                appointment.getAppointmentDate(),
                appointment.getStartTime(),
                !withAilment ? null : appointment.getAilment() != null ? appointment.getAilment() : "General Consultation",
                appointment.getStatus().name(),
                appointment.getPaymentMethod() != null ? appointment.getPaymentMethod().name() : null,
                appointment.getCancelReason(),
                appointment.getCancelledAt()
        );
    }
}
