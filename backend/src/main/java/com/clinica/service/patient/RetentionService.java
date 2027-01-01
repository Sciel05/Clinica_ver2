package com.clinica.service.patient;

import com.clinica.config.ClinicTime;
import com.clinica.dto.patient.RetentionResponse;
import com.clinica.dto.patient.RetentionResponse.Disposal;
import com.clinica.dto.patient.RetentionResponse.DueRecord;
import com.clinica.dto.patient.RetentionResponse.Hold;
import com.clinica.exception.ActionBlockedException;
import com.clinica.exception.ResourceNotFoundException;
import com.clinica.model.audit.AuditLog;
import com.clinica.model.audit.AuditOutcome;
import com.clinica.model.user.Role;
import com.clinica.repository.audit.AuditLogRepository;
import com.clinica.repository.patient.RetentionRepository;
import com.clinica.security.AuthUser;
import com.clinica.service.audit.Actor;
import com.clinica.service.audit.AuditService;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Records past the retention period (docs/DECISIONS.md F12). Nothing is erased by itself: a receptionist requests it, a
 * different person who is an admin approves, and a legal hold stops both. Every change locks the patient row first.
 * READ_COMMITTED, so that after waiting for that lock the checks see what the other transaction just saved.
 */
@Service
@Transactional(isolation = Isolation.READ_COMMITTED, noRollbackFor = ActionBlockedException.class)
public class RetentionService {

    /** DOH Department Circular 2021-0226, outpatient records. The procedure erase_patient holds the same number. */
    private static final int YEARS = 7;
    private static final Duration REVIEW_EVERY = Duration.ofDays(365);

    private final RetentionRepository records;
    private final AuditLogRepository logs;
    private final AuditService audit;
    private final ClinicTime time;

    public RetentionService(RetentionRepository records, AuditLogRepository logs, AuditService audit, ClinicTime time) {
        this.records = records;
        this.logs = logs;
        this.audit = audit;
        this.time = time;
    }

    /** The same lists for both roles, but an admin gets record numbers without names. */
    public RetentionResponse overview(AuthUser caller) {
        boolean admin = caller.role() == Role.ADMIN;
        List<DueRecord> due = records.findDue(limit());
        List<Hold> holds = records.findActiveHolds();
        List<Disposal> requests = records.findRequests(caller.id(), admin);
        if (admin) {
            due = due.stream().map(r -> new DueRecord(r.patientId(), null, r.lastConsultation())).toList();
            holds = holds.stream().map(h -> new Hold(h.id(), h.patientId(), null, h.reason(), h.placedBy(), h.placedAt())).toList();
            requests = requests.stream().map(r -> new Disposal(r.id(), r.patientId(), null, r.lastConsultation(), r.reason(),
                    r.status(), r.requestedBy(), r.requestedAt(), r.decidedBy(), r.decidedAt(), r.canDecide())).toList();
        }
        Instant reviewed = logs.findTopByActionOrderByIdDesc("RETENTION_REVIEWED").map(AuditLog::getOccurredAt).orElse(null);
        boolean reviewDue = reviewed == null || !reviewed.plus(REVIEW_EVERY).isAfter(time.instant());
        audit.record("RETENTION_LIST_VIEWED", AuditOutcome.SUCCESS, Actor.of(caller), null, null, Map.of("due", due.size()));
        return new RetentionResponse(YEARS, due, holds, requests, reviewed, reviewDue);
    }

    /** The admin confirms having gone through the list. */
    public void recordReview(AuthUser caller) {
        audit.record("RETENTION_REVIEWED", AuditOutcome.SUCCESS, Actor.of(caller), null, null,
                Map.of("due", records.findDue(limit()).size()));
    }

    public void requestDisposal(AuthUser caller, Long patientId, String reason) {
        lock(patientId);
        requireDisposable(caller, patientId, "REQUEST");
        if (records.hasPendingRequest(patientId)) {
            throw blocked(caller, patientId, "REQUEST", "REQUEST_PENDING", HttpStatus.CONFLICT, "Erasing this record is already waiting for approval.");
        }
        records.addRequest(patientId, records.lastConsultation(patientId).orElseThrow(), reason.trim(), caller.id(), time.instant());
        log("DISPOSAL_REQUESTED", caller, patientId, null); // the reason is free text: kept on the request only
    }

    /** Erases the record at once. Cannot be undone. */
    public void approve(AuthUser caller, Long requestId) {
        Long patientId = lockForDecision(caller, requestId, "APPROVE");
        requireDisposable(caller, patientId, "APPROVE");
        Map<String, Object> details = detailsOf(requestId);
        records.decide(requestId, "APPROVED", caller.id(), time.instant());
        records.erase(requestId);
        log("DISPOSAL_APPROVED", caller, patientId, details);
    }

    public void reject(AuthUser caller, Long requestId) {
        Long patientId = lockForDecision(caller, requestId, "REJECT");
        records.decide(requestId, "REJECTED", caller.id(), time.instant());
        log("DISPOSAL_REJECTED", caller, patientId, detailsOf(requestId));
    }

    /** Allowed at any age: a case can start at any time. */
    public void placeHold(AuthUser caller, Long patientId, String reason) {
        lock(patientId);
        if (records.isHeld(patientId)) {
            throw blocked(caller, patientId, "HOLD", "LEGAL_HOLD", HttpStatus.CONFLICT, "This record is already under legal hold.");
        }
        records.addHold(patientId, reason.trim(), caller.id(), time.instant());
        log("LEGAL_HOLD_PLACED", caller, patientId, null);
    }

    public void releaseHold(AuthUser caller, Long holdId, String reason) {
        Long patientId = records.findHold(holdId).orElseThrow(() -> new ResourceNotFoundException("Legal hold not found")).patientId();
        records.lockPatient(patientId);
        if (records.findHold(holdId).orElseThrow().released()) {
            throw blocked(caller, patientId, "RELEASE", "ALREADY_RELEASED", HttpStatus.CONFLICT, "This legal hold has already been released.");
        }
        records.releaseHold(holdId, reason.trim(), caller.id(), time.instant());
        log("LEGAL_HOLD_RELEASED", caller, patientId, null);
    }

    // ---- rules ------------------------------------------------------------------------------------------------

    /** A last consultation before this day was more than 7 years ago. */
    private LocalDate limit() {
        return time.today().minusYears(YEARS);
    }

    private void lock(Long patientId) {
        if (!records.lockPatient(patientId)) throw new ResourceNotFoundException("Patient not found");
    }

    private Long lockForDecision(AuthUser caller, Long requestId, String attempt) {
        Long patientId = records.findRequest(requestId).orElseThrow(() -> new ResourceNotFoundException("Request not found")).patientId();
        records.lockPatient(patientId);
        RetentionRepository.Request request = records.findRequest(requestId).orElseThrow(); // again, now that it cannot change
        if (caller.id().equals(request.requestedBy())) {
            throw blocked(caller, patientId, attempt, "OWN_REQUEST", HttpStatus.FORBIDDEN, "You requested this, so another administrator must decide it.");
        }
        if (!"PENDING".equals(request.status())) {
            throw blocked(caller, patientId, attempt, "ALREADY_DECIDED", HttpStatus.CONFLICT, "This request has already been decided.");
        }
        return patientId;
    }

    private void requireDisposable(AuthUser caller, Long patientId, String attempt) {
        if (records.isHeld(patientId)) {
            throw blocked(caller, patientId, attempt, "LEGAL_HOLD", HttpStatus.CONFLICT, "This record is under legal hold and cannot be erased.");
        }
        if (records.lastConsultation(patientId).filter(last -> last.isBefore(limit())).isEmpty()) {
            throw blocked(caller, patientId, attempt, "STILL_RETAINED", HttpStatus.CONFLICT,
                    "This record must be kept until " + YEARS + " years after the last consultation.");
        }
    }

    // ---- audit ------------------------------------------------------------------------------------------------

    private Map<String, Object> detailsOf(Long requestId) {
        return Map.of("requestId", requestId, "requestedBy", records.requesterOf(requestId));
    }

    private void log(String action, AuthUser caller, Long patientId, Map<String, Object> details) {
        audit.record(action, AuditOutcome.SUCCESS, Actor.of(caller), "PATIENT", patientId.toString(), details);
    }

    /** Records the blocked attempt and returns the exception to throw. */
    private ActionBlockedException blocked(AuthUser caller, Long patientId, String attempt, String rule, HttpStatus status, String message) {
        audit.record("DISPOSAL_BLOCKED", AuditOutcome.DENIED, Actor.of(caller), "PATIENT", patientId.toString(),
                Map.of("attempt", attempt, "rule", rule));
        return new ActionBlockedException(status, message);
    }
}
