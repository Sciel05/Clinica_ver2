package com.clinica.repository.appointment;

import com.clinica.model.appointment.Appointment;
import com.clinica.model.appointment.AppointmentStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface AppointmentRepository extends JpaRepository<Appointment, Long> {

    // Retrieves all appointments for a specific doctor on a given date (used to calculate open slots)
    List<Appointment> findByDoctorIdAndAppointmentDate(Long doctorId, LocalDate appointmentDate);

    // Checks if a doctor's slot is already taken (pass CANCELLED to ignore cancelled visits)
    boolean existsByDoctorIdAndAppointmentDateAndStartTimeAndStatusNot(
            Long doctorId, LocalDate appointmentDate, LocalTime startTime, AppointmentStatus ignored);

    // Checks if a doctor has any appointments at all (used before deletion)
    boolean existsByDoctorId(Long doctorId);

    // Checks if a patient is already booked for a specific date and time
    boolean existsByPatientIdAndAppointmentDateAndStartTimeAndStatusNot(
            Long patientId, LocalDate appointmentDate, LocalTime startTime, AppointmentStatus ignored);

    // Visits that let a doctor open records (CareLink decides the statuses and dates), latest first
    @Query("""
            select a from Appointment a
            where a.doctor.id = :doctorId and a.status in :statuses and a.appointmentDate between :from and :to
              and (:patientId is null or a.patient.id = :patientId)
            order by a.appointmentDate desc, a.startTime desc, a.id desc
            """)
    List<Appointment> findCareLinks(@Param("doctorId") Long doctorId, @Param("patientId") Long patientId,
                                    @Param("statuses") Collection<AppointmentStatus> statuses,
                                    @Param("from") LocalDate from, @Param("to") LocalDate to);

    /** Row lock, so completing, cancelling and paying for the same visit happen one after the other. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Appointment a where a.id = :id")
    Optional<Appointment> findByIdForUpdate(@Param("id") Long id);

    // A doctor's own appointments
    List<Appointment> findByDoctorId(Long doctorId);
}
