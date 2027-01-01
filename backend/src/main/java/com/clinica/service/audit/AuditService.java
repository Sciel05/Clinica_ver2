package com.clinica.service.audit;

import com.clinica.dto.admin.AuditCheckpoint;
import com.clinica.exception.InvalidRecordDataException;
import com.clinica.model.audit.AuditChainHead;
import com.clinica.model.audit.AuditLog;
import com.clinica.model.audit.AuditOutcome;
import com.clinica.repository.audit.AuditChainHeadRepository;
import com.clinica.repository.audit.AuditLogRepository;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import tools.jackson.databind.json.JsonMapper;

/**
 * Writes the tamper-evident audit trail (docs/SECURITY_SPEC.md 7). Joins the caller's transaction, so if the
 * audit row cannot be written the business action rolls back with it (fail-closed).
 * Callers must never put passwords, TOTP codes or secrets, session ids or clinical text in {@code details}.
 */
@Service
public class AuditService {

    private static final char SEPARATOR = '\u001f'; // cannot appear in the hashed fields (JSON escapes control chars)

    private final AuditLogRepository auditLogs;
    private final AuditChainHeadRepository chainHead;
    private final JsonMapper json;
    private final Clock clock;
    private final AuditMac mac;

    public AuditService(AuditLogRepository auditLogs, AuditChainHeadRepository chainHead, JsonMapper json, Clock clock,
                        AuditMac mac) {
        this.mac = mac;
        this.auditLogs = auditLogs;
        this.chainHead = chainHead;
        this.json = json;
        this.clock = clock;
    }

    /** Records an event for the current HTTP request (client address and session taken from it). */
    @Transactional
    public void record(String action, AuditOutcome outcome, Actor actor, String targetType, String targetId,
                       Map<String, ?> details) {
        String ip = null;
        String sessionId = null;
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs) {
            HttpServletRequest request = attrs.getRequest();
            ip = request.getRemoteAddr(); // not X-Forwarded-For: it is client-controlled without a trusted proxy
            HttpSession session = request.getSession(false);
            sessionId = session == null ? null : session.getId();
        }
        record(action, outcome, actor, targetType, targetId, details, ip, sessionId);
    }

    /** Records an event outside a request (for example a session timing out). */
    @Transactional
    public void record(String action, AuditOutcome outcome, Actor actor, String targetType, String targetId,
                       Map<String, ?> details, String ip, String sessionId) {
        AuditChainHead head = chainHead.lockHead(); // serializes appends
        String prevHash = head.getLastHash();
        Instant occurredAt = Instant.now(clock).truncatedTo(ChronoUnit.MILLIS);
        String detailsJson = details == null || details.isEmpty() ? null : canonicalJson(details);
        String sessionRef = sessionId == null ? null : sha256Hex(sessionId); // never the raw session id

        String rowHash = mac.hex(hashInput(prevHash, occurredAt, actor.id(), actor.username(), actor.role(), action, targetType,
                targetId, outcome, detailsJson, ip, sessionRef));

        auditLogs.save(new AuditLog(occurredAt, actor.id(), actor.username(), actor.role(), action, targetType,
                targetId, outcome, detailsJson, ip, sessionRef, prevHash, rowHash));
        head.setLastHash(rowHash);
    }

    enum RowState { KEYED, UNKEYED, BROKEN }

    /** KEYED: matches the HMAC. UNKEYED: matches the plain SHA-256 used before, which anyone can compute. */
    RowState check(AuditLog row) {
        String input = hashInput(row.getPrevHash(), row.getOccurredAt(), row.getActorUserId(), row.getActorUsername(),
                row.getActorRole(), row.getAction(), row.getTargetType(), row.getTargetId(), row.getOutcome(),
                canonicalize(row.getDetails()), row.getIpAddress(), row.getSessionRef());
        if (mac.hex(input).equals(row.getRowHash())) return RowState.KEYED;
        return sha256Hex(input).equals(row.getRowHash()) ? RowState.UNKEYED : RowState.BROKEN;
    }

    /**
     * Rows written before the key existed stay as they are: the first keyed row's hash covers the last of them, so
     * from then on they cannot change unnoticed. It does not prove they were untouched before that moment.
     */
    @Transactional
    public void sealUnkeyedRows() {
        chainHead.lockHead();
        auditLogs.findTopByOrderByIdDesc().filter(last -> check(last) == RowState.UNKEYED).ifPresent(last ->
                record("AUDIT_KEY_STARTED", AuditOutcome.SUCCESS, Actor.ANONYMOUS, null, null,
                        Map.of("lastUnkeyedId", last.getId()), null, null));
    }

    /** The newest row, sealed. Its own audit entry comes after it. */
    @Transactional
    public AuditCheckpoint exportCheckpoint(Actor actor) {
        chainHead.lockHead();
        AuditLog last = auditLogs.findTopByOrderByIdDesc()
                .orElseThrow(() -> new InvalidRecordDataException("The audit log is empty."));
        Instant takenAt = Instant.now(clock).truncatedTo(ChronoUnit.MILLIS);
        AuditCheckpoint checkpoint = new AuditCheckpoint(last.getId(), last.getRowHash(), takenAt,
                seal(last.getId(), last.getRowHash(), takenAt));
        record("AUDIT_CHECKPOINT_EXPORTED", AuditOutcome.SUCCESS, actor, null, null, Map.of("rowId", last.getId()));
        return checkpoint;
    }

    boolean sealIsGenuine(AuditCheckpoint c) {
        return seal(c.rowId(), c.rowHash(), c.takenAt()).equals(c.seal());
    }

    /** The first word keeps a seal from ever being a valid row hash, whose input starts with 64 hex digits. */
    private String seal(Long rowId, String rowHash, Instant takenAt) {
        return mac.hex(String.join(String.valueOf(SEPARATOR), "checkpoint", rowId.toString(), rowHash, takenAt.toString()));
    }

    /** Sorted keys, no whitespace: the same text goes into the hash and into the JSON column. */
    private String canonicalJson(Map<String, ?> details) {
        return json.writeValueAsString(new TreeMap<>(details));
    }

    /**
     * What MySQL's JSON column hands back is reformatted (spaces, key order), so the stored text is parsed and
     * written out in the canonical form again before it is hashed.
     */
    @SuppressWarnings("unchecked")
    String canonicalize(String storedDetails) {
        if (storedDetails == null) {
            return null;
        }
        return json.writeValueAsString(json.readValue(storedDetails, TreeMap.class));
    }

    /** prev_hash and the canonical row fields: what a row's hash is computed over (docs/SECURITY_SPEC.md 7.5). */
    static String hashInput(String prevHash, Instant occurredAt, Long actorUserId, String actorUsername, String actorRole,
                          String action, String targetType, String targetId, AuditOutcome outcome, String detailsJson,
                          String ip, String sessionRef) {
        String[] parts = {prevHash, occurredAt.toString(), actorUserId == null ? null : actorUserId.toString(),
                actorUsername, actorRole, action, targetType, targetId, outcome.name(), detailsJson, ip, sessionRef};
        StringBuilder joined = new StringBuilder();
        for (String part : parts) {
            joined.append(part == null ? "" : part).append(SEPARATOR);
        }
        return joined.toString();
    }

    static String sha256Hex(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e); // every JVM ships SHA-256
        }
    }
}
