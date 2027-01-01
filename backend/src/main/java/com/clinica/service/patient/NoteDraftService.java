package com.clinica.service.patient;

import com.clinica.config.ClinicTime;
import com.clinica.dto.patient.NoteDraftResponse;
import com.clinica.model.audit.AuditOutcome;
import com.clinica.repository.patient.NoteDraftRepository;
import com.clinica.repository.patient.NoteDraftRepository.Draft;
import com.clinica.security.AuthUser;
import com.clinica.service.access.CareLink;
import com.clinica.service.audit.Actor;
import com.clinica.service.audit.AuditService;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Notes a doctor is still typing (docs/DECISIONS.md F10), so that a session that ends does not lose them. Only the
 * author gets one back, under the same access rule as the record. PatientService deletes it when the note is added.
 */
@Service
@Transactional
public class NoteDraftService {

    private final NoteDraftRepository drafts;
    private final CareLink careLink;
    private final AuditService audit;
    private final ClinicTime time;
    private final Duration keep;

    public NoteDraftService(NoteDraftRepository drafts, CareLink careLink, AuditService audit, ClinicTime time,
                            @Value("${clinica.drafts.keep}") Duration keep) {
        this.drafts = drafts;
        this.careLink = careLink;
        this.audit = audit;
        this.time = time;
        this.keep = keep;
    }

    public NoteDraftResponse open(AuthUser caller, Long patientId) {
        CareLink.Link link = careLink.requireLinked(caller, patientId);
        Optional<Draft> draft = current(caller, patientId);
        draft.ifPresent(d -> log("NOTE_DRAFT_OPENED", caller, patientId, link));
        return draft.map(this::toResponse).orElse(NoteDraftResponse.NONE);
    }

    /** Called while the doctor types, so only the first save of a draft is logged. */
    public NoteDraftResponse save(AuthUser caller, Long patientId, String text) {
        CareLink.Link link = careLink.requireLinked(caller, patientId);
        if (text.isBlank()) {
            if (drafts.delete(caller.id(), patientId)) log("NOTE_DRAFT_DELETED", caller, patientId, link);
            return NoteDraftResponse.NONE;
        }
        if (current(caller, patientId).isEmpty()) log("NOTE_DRAFT_STARTED", caller, patientId, link);
        Instant now = time.instant();
        drafts.save(caller.id(), patientId, text, now);
        return toResponse(new Draft(text, now));
    }

    /** An expired draft is never shown, even before this job has run. */
    @Scheduled(initialDelayString = "PT1M", fixedDelayString = "PT1H")
    public void deleteExpired() {
        int deleted = drafts.deleteSavedUntil(time.instant().minus(keep));
        if (deleted > 0) {
            audit.record("NOTE_DRAFTS_EXPIRED", AuditOutcome.SUCCESS, Actor.ANONYMOUS, null, null, Map.of("count", deleted));
        }
    }

    private Optional<Draft> current(AuthUser caller, Long patientId) {
        return drafts.find(caller.id(), patientId).filter(d -> d.savedAt().plus(keep).isAfter(time.instant()));
    }

    private void log(String action, AuthUser caller, Long patientId, CareLink.Link link) {
        audit.record(action, AuditOutcome.SUCCESS, Actor.of(caller), "PATIENT", patientId.toString(),
                Map.of("appointmentId", link.appointmentId()));
    }

    private NoteDraftResponse toResponse(Draft draft) {
        return new NoteDraftResponse(draft.text(), draft.savedAt(), draft.savedAt().plus(keep));
    }
}
