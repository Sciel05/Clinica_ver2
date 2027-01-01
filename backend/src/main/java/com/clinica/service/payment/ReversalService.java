package com.clinica.service.payment;

import com.clinica.config.ClinicTime;
import com.clinica.dto.payment.ReversalRequestResponse;
import com.clinica.dto.payment.ReversePaymentRequest;
import com.clinica.exception.ReversalBlockedException;
import com.clinica.exception.ResourceNotFoundException;
import com.clinica.model.appointment.Appointment;
import com.clinica.model.appointment.AppointmentStatus;
import com.clinica.model.audit.AuditOutcome;
import com.clinica.model.payment.Payment;
import com.clinica.model.payment.PaymentStatus;
import com.clinica.model.payment.ReversalRequest;
import com.clinica.model.payment.ReversalStatus;
import com.clinica.model.payment.ReversalType;
import com.clinica.model.user.Role;
import com.clinica.model.user.User;
import com.clinica.repository.appointment.AppointmentRepository;
import com.clinica.repository.payment.PaymentRepository;
import com.clinica.repository.payment.ReversalRequestRepository;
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
 * Two-person voids and refunds (docs/DECISIONS.md F8): a receptionist requests, an admin who neither requested it nor
 * recorded the payment decides. Rows are always locked in the order appointment, payment, request, so simultaneous
 * calls for one payment run one after the other.
 */
@Service
@Transactional(noRollbackFor = ReversalBlockedException.class)
public class ReversalService {

    private final ReversalRequestRepository requests;
    private final PaymentRepository payments;
    private final AppointmentRepository appointments;
    private final UserRepository users;
    private final AuditService audit;
    private final ClinicTime time;

    public ReversalService(ReversalRequestRepository requests, PaymentRepository payments, AppointmentRepository appointments,
                         UserRepository users, AuditService audit, ClinicTime time) {
        this.requests = requests;
        this.payments = payments;
        this.appointments = appointments;
        this.users = users;
        this.audit = audit;
        this.time = time;
    }

    /** POST /payments/{id}/reversal-requests. The payment itself is not touched. */
    public ReversalRequestResponse request(AuthUser caller, Long paymentId, ReversePaymentRequest body) {
        Long appointmentId = payments.findAppointmentIdOf(paymentId)
                .orElseThrow(() -> new ResourceNotFoundException("Payment not found"));
        appointments.findByIdForUpdate(appointmentId).orElseThrow();
        Payment payment = payments.findByIdForUpdate(paymentId).orElseThrow();
        if (payment.getStatus() != PaymentStatus.PAID) {
            throw blocked(caller, payment, body.type(), "REQUEST", "NOT_PAID", HttpStatus.CONFLICT, "This payment has already been voided or refunded.");
        }
        if (requests.findPendingForUpdate(paymentId).isPresent()) {
            throw blocked(caller, payment, body.type(), "REQUEST", "REQUEST_PENDING", HttpStatus.CONFLICT,
                    "A void or refund of this payment is already waiting for approval.");
        }
        ReversalRequest saved = requests.save(new ReversalRequest(payment, body.type(), body.reason().trim(), caller.id(), time.instant()));
        // The reason is free text: kept on the request only
        audit.record(body.type() + "_REQUESTED", AuditOutcome.SUCCESS, Actor.of(caller), "APPOINTMENT", appointmentId.toString(),
                Map.of("paymentId", paymentId, "requestId", saved.getId()));
        return toResponses(List.of(saved), caller).get(0);
    }

    public ReversalRequestResponse approve(AuthUser caller, Long requestId) {
        return decide(caller, requestId, ReversalStatus.APPROVED);
    }

    public ReversalRequestResponse reject(AuthUser caller, Long requestId) {
        return decide(caller, requestId, ReversalStatus.REJECTED);
    }

    private ReversalRequestResponse decide(AuthUser caller, Long requestId, ReversalStatus decision) {
        Long paymentId = requests.findPaymentIdOf(requestId)
                .orElseThrow(() -> new ResourceNotFoundException("Request not found"));
        Long appointmentId = payments.findAppointmentIdOf(paymentId).orElseThrow();
        Appointment appointment = appointments.findByIdForUpdate(appointmentId).orElseThrow();
        Payment payment = payments.findByIdForUpdate(paymentId).orElseThrow();
        ReversalRequest request = requests.findByIdForUpdate(requestId).orElseThrow();

        String attempt = decision == ReversalStatus.APPROVED ? "APPROVE" : "REJECT";
        if (caller.id().equals(request.getRequestedBy())) {
            throw blocked(caller, payment, request.getType(), attempt, "OWN_REQUEST", HttpStatus.FORBIDDEN,
                    "You requested this, so another administrator must decide it.");
        }
        if (caller.id().equals(payment.getRecordedBy())) {
            throw blocked(caller, payment, request.getType(), attempt, "RECORDED_PAYMENT", HttpStatus.FORBIDDEN,
                    "You recorded this payment, so another administrator must decide.");
        }
        if (request.getStatus() != ReversalStatus.PENDING) {
            throw blocked(caller, payment, request.getType(), attempt, "ALREADY_DECIDED", HttpStatus.CONFLICT,
                    "This request has already been decided.");
        }

        request.decide(decision, caller.id(), time.instant());
        if (decision == ReversalStatus.APPROVED) {
            payment.reverse(request.getType().result(), caller.id(), time.instant(), request.getReason());
            appointment.setStatus(AppointmentStatus.COMPLETED);
        }
        String requester = users.findById(request.getRequestedBy()).map(User::getUsername).orElse("unknown");
        audit.record(request.getType() + "_" + decision, AuditOutcome.SUCCESS,
                Actor.of(caller), "APPOINTMENT", appointmentId.toString(),
                Map.of("paymentId", paymentId, "requestId", requestId, "requestedBy", requester));
        return toResponses(List.of(request), caller).get(0);
    }

    /** GET /admin/reversal-requests, newest first. */
    public List<ReversalRequestResponse> list(AuthUser caller) {
        List<ReversalRequestResponse> result = toResponses(requests.findAllByOrderByIdDesc(), caller);
        audit.record("REVERSAL_REQUEST_LIST_VIEWED", AuditOutcome.SUCCESS, Actor.of(caller), null, null,
                Map.of("count", result.size()));
        return result;
    }

    /** Records the blocked attempt and returns the exception to throw. */
    private ReversalBlockedException blocked(AuthUser caller, Payment payment, ReversalType type, String attempt, String rule,
                                            HttpStatus status, String message) {
        audit.record(type + "_BLOCKED", AuditOutcome.DENIED, Actor.of(caller), "APPOINTMENT",
                payment.getAppointment().getId().toString(),
                Map.of("paymentId", payment.getId(), "attempt", attempt, "rule", rule));
        return new ReversalBlockedException(status, message);
    }

    private List<ReversalRequestResponse> toResponses(List<ReversalRequest> found, AuthUser caller) {
        var ids = found.stream()
                .flatMap(r -> Stream.of(r.getPayment().getRecordedBy(), r.getRequestedBy(), r.getDecidedBy()))
                .filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, String> names = users.findAllById(ids).stream().collect(Collectors.toMap(User::getId, User::getFullName));
        return found.stream().map(r -> {
            Payment p = r.getPayment();
            boolean canDecide = r.getStatus() == ReversalStatus.PENDING && caller.role() == Role.ADMIN
                    && !caller.id().equals(r.getRequestedBy()) && !caller.id().equals(p.getRecordedBy());
            return new ReversalRequestResponse(r.getId(), p.getId(), p.getAppointment().getId(), p.getAmount(),
                    p.getMethod().name(), r.getType().name(), r.getReason(), r.getStatus().name(),
                    p.getRecordedBy() == null ? null : names.get(p.getRecordedBy()),
                    names.get(r.getRequestedBy()), r.getRequestedAt(),
                    r.getDecidedBy() == null ? null : names.get(r.getDecidedBy()), r.getDecidedAt(), canDecide);
        }).toList();
    }
}
