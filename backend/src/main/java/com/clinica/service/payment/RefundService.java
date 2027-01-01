package com.clinica.service.payment;

import com.clinica.config.ClinicTime;
import com.clinica.dto.payment.RefundRequestResponse;
import com.clinica.exception.RefundBlockedException;
import com.clinica.exception.ResourceNotFoundException;
import com.clinica.model.appointment.Appointment;
import com.clinica.model.appointment.AppointmentStatus;
import com.clinica.model.audit.AuditOutcome;
import com.clinica.model.payment.Payment;
import com.clinica.model.payment.PaymentStatus;
import com.clinica.model.payment.RefundRequest;
import com.clinica.model.payment.RefundStatus;
import com.clinica.model.user.Role;
import com.clinica.model.user.User;
import com.clinica.repository.appointment.AppointmentRepository;
import com.clinica.repository.payment.PaymentRepository;
import com.clinica.repository.payment.RefundRequestRepository;
import com.clinica.repository.user.UserRepository;
import com.clinica.security.AuthUser;
import com.clinica.service.audit.Actor;
import com.clinica.service.audit.AuditService;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Two-person refunds (docs/DECISIONS.md F8): a receptionist requests, an admin who neither requested the refund nor
 * recorded the payment decides. Rows are always locked in the order appointment, payment, request, so simultaneous
 * calls for one payment run one after the other.
 */
@Service
@Transactional(noRollbackFor = RefundBlockedException.class)
public class RefundService {

    private final RefundRequestRepository refunds;
    private final PaymentRepository payments;
    private final AppointmentRepository appointments;
    private final UserRepository users;
    private final AuditService audit;
    private final ClinicTime time;

    public RefundService(RefundRequestRepository refunds, PaymentRepository payments, AppointmentRepository appointments,
                         UserRepository users, AuditService audit, ClinicTime time) {
        this.refunds = refunds;
        this.payments = payments;
        this.appointments = appointments;
        this.users = users;
        this.audit = audit;
        this.time = time;
    }

    /** POST /payments/{id}/refund-requests. The payment itself is not touched. */
    public RefundRequestResponse request(AuthUser caller, Long paymentId, String reason) {
        Long appointmentId = payments.findAppointmentIdOf(paymentId)
                .orElseThrow(() -> new ResourceNotFoundException("Payment not found"));
        appointments.findByIdForUpdate(appointmentId).orElseThrow();
        Payment payment = payments.findByIdForUpdate(paymentId).orElseThrow();
        if (payment.getStatus() != PaymentStatus.PAID) {
            throw blocked(caller, payment, "REQUEST", "NOT_PAID", HttpStatus.CONFLICT, "Only a paid payment can be refunded.");
        }
        if (refunds.findPendingForUpdate(paymentId).isPresent()) {
            throw blocked(caller, payment, "REQUEST", "REFUND_PENDING", HttpStatus.CONFLICT,
                    "A refund of this payment is already waiting for approval.");
        }
        RefundRequest saved = refunds.save(new RefundRequest(payment, reason.trim(), caller.id(), time.instant()));
        // The reason is free text: kept on the request only
        audit.record("REFUND_REQUESTED", AuditOutcome.SUCCESS, Actor.of(caller), "APPOINTMENT", appointmentId.toString(),
                Map.of("paymentId", paymentId, "refundRequestId", saved.getId()));
        return toResponses(List.of(saved), caller).get(0);
    }

    public RefundRequestResponse approve(AuthUser caller, Long requestId) {
        return decide(caller, requestId, RefundStatus.APPROVED);
    }

    public RefundRequestResponse reject(AuthUser caller, Long requestId) {
        return decide(caller, requestId, RefundStatus.REJECTED);
    }

    private RefundRequestResponse decide(AuthUser caller, Long requestId, RefundStatus decision) {
        Long paymentId = refunds.findPaymentIdOf(requestId)
                .orElseThrow(() -> new ResourceNotFoundException("Refund request not found"));
        Long appointmentId = payments.findAppointmentIdOf(paymentId).orElseThrow();
        Appointment appointment = appointments.findByIdForUpdate(appointmentId).orElseThrow();
        Payment payment = payments.findByIdForUpdate(paymentId).orElseThrow();
        RefundRequest request = refunds.findByIdForUpdate(requestId).orElseThrow();

        String attempt = decision == RefundStatus.APPROVED ? "APPROVE" : "REJECT";
        if (caller.id().equals(request.getRequestedBy())) {
            throw blocked(caller, payment, attempt, "OWN_REQUEST", HttpStatus.FORBIDDEN,
                    "You requested this refund, so another administrator must decide it.");
        }
        if (caller.id().equals(payment.getRecordedBy())) {
            throw blocked(caller, payment, attempt, "RECORDED_PAYMENT", HttpStatus.FORBIDDEN,
                    "You recorded this payment, so another administrator must decide the refund.");
        }
        if (request.getStatus() != RefundStatus.PENDING) {
            throw blocked(caller, payment, attempt, "ALREADY_DECIDED", HttpStatus.CONFLICT,
                    "This refund request has already been decided.");
        }

        request.decide(decision, caller.id(), time.instant());
        if (decision == RefundStatus.APPROVED) {
            payment.reverse(PaymentStatus.REFUNDED, caller.id(), time.instant(), request.getReason());
            appointment.setStatus(AppointmentStatus.COMPLETED);
        }
        String requester = users.findById(request.getRequestedBy()).map(User::getUsername).orElse("unknown");
        audit.record(decision == RefundStatus.APPROVED ? "REFUND_APPROVED" : "REFUND_REJECTED", AuditOutcome.SUCCESS,
                Actor.of(caller), "APPOINTMENT", appointmentId.toString(),
                Map.of("paymentId", paymentId, "refundRequestId", requestId, "requestedBy", requester));
        return toResponses(List.of(request), caller).get(0);
    }

    /** GET /admin/refund-requests, newest first. */
    public List<RefundRequestResponse> list(AuthUser caller) {
        List<RefundRequestResponse> result = toResponses(refunds.findAllByOrderByIdDesc(), caller);
        audit.record("REFUND_REQUEST_LIST_VIEWED", AuditOutcome.SUCCESS, Actor.of(caller), null, null,
                Map.of("count", result.size()));
        return result;
    }

    /** Records the blocked attempt and returns the exception to throw. */
    public RefundBlockedException blocked(AuthUser caller, Payment payment, String attempt, String rule, HttpStatus status, String message) {
        audit.record("REFUND_BLOCKED", AuditOutcome.DENIED, Actor.of(caller), "APPOINTMENT",
                payment.getAppointment().getId().toString(),
                Map.of("paymentId", payment.getId(), "attempt", attempt, "rule", rule));
        return new RefundBlockedException(status, message);
    }

    private List<RefundRequestResponse> toResponses(List<RefundRequest> requests, AuthUser caller) {
        var ids = requests.stream()
                .flatMap(r -> Stream.of(r.getPayment().getRecordedBy(), r.getRequestedBy(), r.getDecidedBy()))
                .filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, String> names = users.findAllById(ids).stream().collect(Collectors.toMap(User::getId, User::getFullName));
        return requests.stream().map(r -> {
            Payment p = r.getPayment();
            boolean canDecide = r.getStatus() == RefundStatus.PENDING && caller.role() == Role.ADMIN
                    && !caller.id().equals(r.getRequestedBy()) && !caller.id().equals(p.getRecordedBy());
            return new RefundRequestResponse(r.getId(), p.getId(), p.getAppointment().getId(), p.getAmount(),
                    p.getMethod().name(), r.getReason(), r.getStatus().name(),
                    p.getRecordedBy() == null ? null : names.get(p.getRecordedBy()),
                    names.get(r.getRequestedBy()), r.getRequestedAt(),
                    r.getDecidedBy() == null ? null : names.get(r.getDecidedBy()), r.getDecidedAt(), canDecide);
        }).toList();
    }
}
