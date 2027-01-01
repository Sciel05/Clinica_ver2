package com.clinica.repository.payment;

import com.clinica.model.payment.RefundRequest;
import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RefundRequestRepository extends JpaRepository<RefundRequest, Long> {

    /** Locking read: sees a request another transaction just committed. Lock the appointment first. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from RefundRequest r where r.payment.id = :paymentId and r.status = com.clinica.model.payment.RefundStatus.PENDING")
    Optional<RefundRequest> findPendingForUpdate(@Param("paymentId") Long paymentId);

    /** Locking read: sees a decision another transaction just committed. Lock the appointment first. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from RefundRequest r where r.id = :id")
    Optional<RefundRequest> findByIdForUpdate(@Param("id") Long id);

    @Query("select r.payment.id from RefundRequest r where r.id = :id")
    Optional<Long> findPaymentIdOf(@Param("id") Long id);

    List<RefundRequest> findByPaymentIdInOrderById(Collection<Long> paymentIds);

    List<RefundRequest> findAllByOrderByIdDesc();
}
