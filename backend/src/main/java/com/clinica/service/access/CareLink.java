package com.clinica.service.access;

import com.clinica.config.ClinicTime;
import com.clinica.model.appointment.Appointment;
import com.clinica.model.appointment.AppointmentStatus;
import com.clinica.model.user.Role;
import com.clinica.model.user.User;
import com.clinica.repository.appointment.AppointmentRepository;
import com.clinica.repository.doctor.DoctorRepository;
import com.clinica.repository.user.UserRepository;
import com.clinica.security.AuthUser;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

/**
 * Object-level access for doctors (docs/SECURITY_SPEC.md 4.2): a doctor reaches a patient only through a visit that is
 * SCHEDULED, COMPLETED or PAID, from some days before it until some days after it. A cancelled visit, or one outside
 * that window, grants nothing. The visit that justifies an access goes into its audit entry. The doctor is always taken from the account in the
 * database, never from an id the client sent. A disabled account, or one with a missing or deleted doctor link,
 * is denied everything.
 */
@Component
public class CareLink {

    private static final String DENIED = "You do not have permission to perform this action.";

    private static final Set<AppointmentStatus> LINKING =
            Set.of(AppointmentStatus.SCHEDULED, AppointmentStatus.COMPLETED, AppointmentStatus.PAID);

    /** A doctor's access to one patient, and the visit that justifies it. */
    public record Link(Long doctorId, Long appointmentId) {}

    private final UserRepository users;
    private final DoctorRepository doctors;
    private final AppointmentRepository appointments;
    private final ClinicTime time;
    private final int daysBefore;
    private final int daysAfter;

    public CareLink(UserRepository users, DoctorRepository doctors, AppointmentRepository appointments, ClinicTime time,
                    @Value("${clinica.access.days-before}") int daysBefore,
                    @Value("${clinica.access.days-after}") int daysAfter) {
        this.time = time;
        this.daysBefore = daysBefore;
        this.daysAfter = daysAfter;
        this.users = users;
        this.doctors = doctors;
        this.appointments = appointments;
    }

    /** The doctor record behind this signed-in doctor, or AccessDeniedException. */
    public Long requireDoctorId(AuthUser caller) {
        if (caller.role() != Role.DOCTOR) {
            throw new AccessDeniedException(DENIED);
        }
        User account = users.findById(caller.id()).orElseThrow(() -> new AccessDeniedException(DENIED));
        Long doctorId = account.getDoctorId();
        if (!account.isEnabled() || account.getRole() != Role.DOCTOR || doctorId == null || !doctors.existsById(doctorId)) {
            throw new AccessDeniedException(DENIED);
        }
        return doctorId;
    }

    /** Denies with 403 for a patient that is not linked and for one that does not exist, so ids reveal nothing. */
    public Link requireLinked(AuthUser caller, Long patientId) {
        Long doctorId = requireDoctorId(caller);
        List<Appointment> visits = find(doctorId, patientId);
        if (visits.isEmpty()) {
            throw new AccessDeniedException(DENIED);
        }
        return new Link(doctorId, visits.get(0).getId());
    }

    /** Every visit that currently opens a record to this doctor, latest first. */
    public List<Appointment> currentVisits(Long doctorId) {
        return find(doctorId, null);
    }

    /** Whether this visit currently opens the patient's record to its doctor. */
    public boolean opensRecord(Appointment visit) {
        LocalDate date = visit.getAppointmentDate();
        return LINKING.contains(visit.getStatus()) && !date.isBefore(earliest()) && !date.isAfter(latest());
    }

    private List<Appointment> find(Long doctorId, Long patientId) {
        return appointments.findCareLinks(doctorId, patientId, LINKING, earliest(), latest());
    }

    /** The oldest visit date that still grants access today, and the furthest one ahead that already does. */
    private LocalDate earliest() {
        return time.today().minusDays(daysAfter);
    }

    private LocalDate latest() {
        return time.today().plusDays(daysBefore);
    }
}
