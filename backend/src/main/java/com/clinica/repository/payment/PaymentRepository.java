package com.clinica.repository.payment;

import com.clinica.model.payment.Payment;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface PaymentRepository extends JpaRepository<Payment, Long> {

    /** True while a payment counts for this appointment; voided and refunded ones do not. */
    @Query("select count(p) > 0 from Payment p where p.appointment.id = :appointmentId and p.status in (com.clinica.model.payment.PaymentStatus.UNPAID, com.clinica.model.payment.PaymentStatus.PAID)")
    boolean existsActive(@Param("appointmentId") Long appointmentId);

    /** Locking read: sees a reversal another request just committed. Lock the appointment first. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Payment p where p.id = :id")
    Optional<Payment> findByIdForUpdate(@Param("id") Long id);

    @Query("select p.appointment.id from Payment p where p.id = :id")
    Optional<Long> findAppointmentIdOf(@Param("id") Long id);

    Optional<Payment> findByGatewayReference(String gatewayReference);
}
