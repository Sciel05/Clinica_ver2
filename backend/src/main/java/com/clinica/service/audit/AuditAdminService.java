package com.clinica.service.audit;

import com.clinica.dto.admin.AuditCheckpoint;
import com.clinica.dto.admin.AuditLogResponse;
import com.clinica.dto.admin.AuditPageResponse;
import com.clinica.config.ClinicTime;
import com.clinica.dto.admin.ChainVerificationResponse;
import com.clinica.dto.admin.CheckpointStatusResponse;
import com.clinica.exception.InvalidRecordDataException;
import com.clinica.model.audit.AuditChainHead;
import com.clinica.model.audit.AuditLog;
import com.clinica.model.audit.AuditOutcome;
import com.clinica.repository.audit.AuditChainHeadRepository;
import com.clinica.repository.audit.AuditLogRepository;
import com.clinica.security.AuthUser;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Read-only access to the audit trail for the admin (docs/SECURITY_SPEC.md 7 and 8.1). Looking at the log is
 * itself audited, in the same transaction, so a view that cannot be recorded is not served.
 */
@Service
public class AuditAdminService {

    static final int MAX_PAGE_SIZE = 100;
    private static final String GENESIS_HASH = "0".repeat(64);

    private final AuditLogRepository logs;
    private final AuditChainHeadRepository head;
    private final AuditService audit;
    private final JsonMapper json;
    private final ClinicTime time;
    private final int checkpointEveryDays;

    public AuditAdminService(AuditLogRepository logs, AuditChainHeadRepository head, AuditService audit, JsonMapper json,
                             ClinicTime time, @Value("${clinica.audit.checkpoint-every-days}") int checkpointEveryDays) {
        this.time = time;
        this.checkpointEveryDays = checkpointEveryDays;
        this.logs = logs;
        this.head = head;
        this.audit = audit;
        this.json = json;
    }

    @Transactional
    public AuditPageResponse search(AuthUser caller, Instant from, Instant to, String actor, String action, int page,
                                    int size) {
        if (from != null && to != null && !from.isBefore(to)) {
            throw new InvalidRecordDataException("The start of the date range must be before its end.");
        }
        actor = blankToNull(actor);
        action = blankToNull(action);
        Page<AuditLog> result = logs.search(from, to, actor, action,
                PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), MAX_PAGE_SIZE)));

        Map<String, Object> viewed = new LinkedHashMap<>();
        viewed.put("results", result.getNumberOfElements());
        viewed.put("page", result.getNumber());
        if (from != null) viewed.put("from", from.toString());
        if (to != null) viewed.put("to", to.toString());
        if (actor != null) viewed.put("actor", actor);
        if (action != null) viewed.put("action", action);
        audit.record("AUDIT_LOG_VIEWED", AuditOutcome.SUCCESS, Actor.of(caller), null, null, viewed);

        List<AuditLogResponse> rows = result.getContent().stream()
                .map(row -> AuditLogResponse.of(row, parse(row.getDetails()))).toList();
        return new AuditPageResponse(rows, result.getNumber(), result.getSize(), result.getTotalElements(),
                result.getTotalPages());
    }

    /**
     * Recomputes every row's hash and link from the first row, and checks the last hash against the chain head.
     * Rows from before hashes were keyed are accepted only ahead of the first keyed one. With a checkpoint, the row it
     * names must still exist with the same hash, which also catches a removed end or a rebuilt log.
     * Reads run on one snapshot (the head is read first) so rows appended meanwhile do not look like tampering.
     */
    @Transactional
    public ChainVerificationResponse verify(AuthUser caller, AuditCheckpoint checkpoint) {
        AuditChainHead current = head.findById(1).orElseThrow(() -> new IllegalStateException("audit_chain_head is missing"));
        String expectedHead = current.getLastHash();

        String previous = GENESIS_HASH;
        long checked = 0;
        long lastId = 0;
        long unkeyed = 0;
        String hashAtCheckpoint = null;
        Long brokenId = null;
        String reason = null;

        scan:
        while (true) {
            List<AuditLog> batch = logs.findTop500ByIdGreaterThanOrderByIdAsc(lastId);
            if (batch.isEmpty()) {
                break;
            }
            for (AuditLog row : batch) {
                lastId = row.getId();
                if (!previous.equals(row.getPrevHash())) {
                    brokenId = row.getId();
                    reason = "A row is missing or was altered: its link to the previous row does not match.";
                    break scan;
                }
                AuditService.RowState state = audit.check(row);
                if (state == AuditService.RowState.UNKEYED && unkeyed == checked) {
                    unkeyed++; // only older rows came before it
                } else if (state != AuditService.RowState.KEYED) {
                    brokenId = row.getId();
                    reason = "The contents of this row do not match its keyed hash (or the audit key was changed).";
                    break scan;
                }
                previous = row.getRowHash();
                if (checkpoint != null && row.getId().equals(checkpoint.rowId())) hashAtCheckpoint = previous;
                checked++;
            }
        }
        if (brokenId == null && !previous.equals(expectedHead)) {
            brokenId = lastId == 0 ? null : lastId;
            reason = "The newest rows are missing: the last row does not match the recorded end of the chain.";
        }

        if (reason == null && checked > 0 && unkeyed == checked) {
            reason = "No row carries a keyed hash, so the whole log could have been rewritten.";
        }
        if (reason == null && checkpoint != null) {
            if (!audit.sealIsGenuine(checkpoint)) {
                reason = "This checkpoint file was altered, or was not made by this system.";
            } else if (!checkpoint.rowHash().equals(hashAtCheckpoint)) {
                brokenId = checkpoint.rowId();
                reason = "The log no longer contains the row saved in this checkpoint: rows were removed or rewritten.";
            }
        }

        ChainVerificationResponse result = new ChainVerificationResponse(reason == null, checked, unkeyed,
                checkpoint == null ? null : checkpoint.rowId(), brokenId, reason);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("valid", result.valid());
        details.put("checked", checked);
        if (checkpoint != null) details.put("checkpointRowId", checkpoint.rowId());
        if (brokenId != null) details.put("firstBrokenId", brokenId);
        audit.record("AUDIT_CHAIN_VERIFIED", result.valid() ? AuditOutcome.SUCCESS : AuditOutcome.FAILURE,
                Actor.of(caller), null, null, details);
        return result;
    }

    /**
     * Whether the admin should save a checkpoint (docs/DECISIONS.md F11). The log itself says when one was last
     * downloaded. Not audited: it shows no entry of the log.
     */
    @Transactional(readOnly = true)
    public CheckpointStatusResponse checkpointStatus() {
        Instant last = logs.findTopByActionOrderByIdDesc("AUDIT_CHECKPOINT_EXPORTED").map(AuditLog::getOccurredAt).orElse(null);
        boolean due = last == null || !last.plus(Duration.ofDays(checkpointEveryDays)).isAfter(time.instant());
        return new CheckpointStatusResponse(last, checkpointEveryDays, due);
    }

    private Map<String, Object> parse(String storedDetails) {
        if (storedDetails == null) {
            return null;
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> map = json.readValue(storedDetails, LinkedHashMap.class);
        return map;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
