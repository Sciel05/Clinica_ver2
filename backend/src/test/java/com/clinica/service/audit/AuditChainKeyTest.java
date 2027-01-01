package com.clinica.service.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.clinica.dto.admin.AuditCheckpoint;
import com.clinica.dto.admin.ChainVerificationResponse;
import com.clinica.model.audit.AuditChainHead;
import com.clinica.model.audit.AuditLog;
import com.clinica.model.audit.AuditOutcome;
import com.clinica.model.user.Role;
import com.clinica.repository.audit.AuditChainHeadRepository;
import com.clinica.repository.audit.AuditLogRepository;
import com.clinica.security.AuthUser;
import com.clinica.support.Evidence;
import com.clinica.support.EvidenceExtension;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;

/**
 * docs/DECISIONS.md F7. An attacker with full control of the database, but not the key, works on a small log held in
 * memory: the real writing and checking code runs, only the two tables are replaced by lists.
 */
@ExtendWith(EvidenceExtension.class)
class AuditChainKeyTest {

    private static final String KEY = "Hx4dHBsaGRgXFhUUExIREA8ODQwLCgkIBwYFBAMCAQA=";
    private static final AuthUser ADMIN = new AuthUser(1L, "admin1", "Admin", Role.ADMIN, null);

    private final List<AuditLog> log = new ArrayList<>();
    private final AuditChainHead head = newHead();
    private AuditService audit;
    private AuditAdminService admin;

    @BeforeEach
    void emptyLog() {
        head.setLastHash("0".repeat(64));
        audit = service(KEY);
        admin = new AuditAdminService(logs(), heads(), audit, JsonMapper.builder().build(), null, 7);
    }

    private static AuditChainHead newHead() {
        try {
            var constructor = AuditChainHead.class.getDeclaredConstructor();
            constructor.setAccessible(true);
            return constructor.newInstance();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private AuditService service(String key) {
        return new AuditService(logs(), heads(), JsonMapper.builder().build(), Clock.systemUTC(), new AuditMac(key));
    }

    private AuditChainHeadRepository heads() {
        AuditChainHeadRepository repo = mock(AuditChainHeadRepository.class);
        when(repo.lockHead()).thenReturn(head);
        when(repo.findById(1)).thenReturn(Optional.of(head));
        return repo;
    }

    private AuditLogRepository logs() {
        AuditLogRepository repo = mock(AuditLogRepository.class);
        when(repo.save(any())).thenAnswer(call -> {
            AuditLog row = call.getArgument(0);
            ReflectionTestUtils.setField(row, "id", log.isEmpty() ? 1L : log.get(log.size() - 1).getId() + 1);
            log.add(row);
            return row;
        });
        when(repo.findTopByOrderByIdDesc()).thenAnswer(call -> log.isEmpty() ? Optional.empty() : Optional.of(log.get(log.size() - 1)));
        when(repo.findTop500ByIdGreaterThanOrderByIdAsc(any())).thenAnswer(call ->
                log.stream().filter(row -> row.getId() > call.<Long>getArgument(0)).limit(500).toList());
        return repo;
    }

    private void keyedRows(int count) {
        for (int i = 0; i < count; i++) {
            audit.record("PATIENT_LIST_VIEWED", AuditOutcome.SUCCESS, new Actor(2L, "rita", "RECEPTIONIST"), null, null,
                    Map.of("count", i), null, null);
        }
    }

    /** A row with the old plain SHA-256, which needs no key: what the system wrote before, and all an attacker can make. */
    private void unkeyedRow(String username) {
        Instant at = Instant.parse("2026-12-01T00:00:00Z");
        String previous = head.getLastHash();
        String hash = AuditService.sha256Hex(AuditService.hashInput(previous, at, 2L, username, "RECEPTIONIST",
                "PATIENT_LIST_VIEWED", null, null, AuditOutcome.SUCCESS, null, null, null));
        AuditLog row = new AuditLog(at, 2L, username, "RECEPTIONIST", "PATIENT_LIST_VIEWED", null, null,
                AuditOutcome.SUCCESS, null, null, null, previous, hash);
        ReflectionTestUtils.setField(row, "id", (long) log.size() + 1);
        log.add(row);
        head.setLastHash(hash);
    }

    /** Recomputes every hash from a position on with plain SHA-256, and the end of the chain. */
    private void rebuildFrom(int index) {
        String previous = index == 0 ? "0".repeat(64) : log.get(index - 1).getRowHash();
        for (AuditLog row : log.subList(index, log.size())) {
            ReflectionTestUtils.setField(row, "prevHash", previous);
            previous = AuditService.sha256Hex(AuditService.hashInput(previous, row.getOccurredAt(), row.getActorUserId(),
                    row.getActorUsername(), row.getActorRole(), row.getAction(), row.getTargetType(), row.getTargetId(),
                    row.getOutcome(), audit.canonicalize(row.getDetails()), row.getIpAddress(), row.getSessionRef()));
            ReflectionTestUtils.setField(row, "rowHash", previous);
        }
        head.setLastHash(previous);
    }

    @Test
    @Evidence(input = "Three rows from before the key, a restart, two new rows", expected = "Valid: 6 rows checked, 3 of them reported as unkeyed; a second restart adds nothing")
    void oldRowsStayValidAndAreCountedSeparately() {
        for (int i = 0; i < 3; i++) unkeyedRow("rita");
        audit.sealUnkeyedRows();
        audit.sealUnkeyedRows();
        keyedRows(2);
        ChainVerificationResponse result = admin.verify(ADMIN, null);
        assertThat(result.valid()).isTrue();
        assertThat(result.checked()).isEqualTo(6);
        assertThat(result.unkeyed()).isEqualTo(3);
    }

    @Test
    @Evidence(input = "Attacker edits an old unkeyed row after the seal and rebuilds the unkeyed part", expected = "Invalid at the first keyed row")
    void oldRowsCannotChangeOnceSealed() {
        unkeyedRow("rita");
        unkeyedRow("rita");
        audit.sealUnkeyedRows();
        AuditLog seal = log.remove(2);
        String end = head.getLastHash();
        ReflectionTestUtils.setField(log.get(0), "actorUsername", "someone-else");
        rebuildFrom(0);
        ReflectionTestUtils.setField(seal, "prevHash", head.getLastHash());
        log.add(seal);
        head.setLastHash(end);
        ChainVerificationResponse result = admin.verify(ADMIN, null);
        assertThat(result.valid()).isFalse();
        assertThat(result.firstBrokenId()).isEqualTo(3);
    }

    @Test
    @Evidence(input = "Attacker edits a keyed row and recomputes every later hash and the recorded end without the key",
            expected = "Invalid at the edited row (the unkeyed chain used before accepted this)")
    void anEditFollowedByARebuildIsFound() {
        keyedRows(5);
        ReflectionTestUtils.setField(log.get(2), "actorUsername", "someone-else");
        rebuildFrom(2);
        ChainVerificationResponse result = admin.verify(ADMIN, null);
        assertThat(result.valid()).isFalse();
        assertThat(result.firstBrokenId()).isEqualTo(3);
    }

    @Test
    @Evidence(input = "Attacker rebuilds the whole log without the key", expected = "Invalid: no row carries a keyed hash")
    void aFullyRebuiltLogIsFound() {
        keyedRows(5);
        rebuildFrom(0);
        ChainVerificationResponse result = admin.verify(ADMIN, null);
        assertThat(result.valid()).isFalse();
        assertThat(result.reason()).contains("No row carries a keyed hash");
    }

    @Test
    @Evidence(input = "Attacker rebuilds the whole log without the key, the system restarts and seals it; check without and with an earlier checkpoint",
            expected = "Passes without the checkpoint (known limit, all rows counted as unkeyed); fails with it")
    void aRebuildHiddenByARestartNeedsTheCheckpoint() {
        keyedRows(5);
        AuditCheckpoint saved = audit.exportCheckpoint(Actor.of(ADMIN));
        rebuildFrom(0);
        audit.sealUnkeyedRows();
        ChainVerificationResponse plain = admin.verify(ADMIN, null);
        assertThat(plain.valid()).isTrue();
        assertThat(plain.unkeyed()).isEqualTo(6);
        assertThat(admin.verify(ADMIN, saved).valid()).isFalse();
    }

    @Test
    @Evidence(input = "Attacker empties the log and resets the end of the chain; check with an earlier checkpoint", expected = "Invalid: the saved row is gone")
    void anEmptiedLogIsFoundWithACheckpoint() {
        keyedRows(3);
        AuditCheckpoint saved = audit.exportCheckpoint(Actor.of(ADMIN));
        log.clear();
        head.setLastHash("0".repeat(64));
        assertThat(admin.verify(ADMIN, saved).firstBrokenId()).isEqualTo(saved.rowId());
    }

    @Test
    @Evidence(input = "Checkpoint files with one field changed: row id, hash or time", expected = "Invalid: the file was altered")
    void anAlteredCheckpointIsRecognised() {
        keyedRows(3);
        AuditCheckpoint c = audit.exportCheckpoint(Actor.of(ADMIN));
        assertThat(admin.verify(ADMIN, c).valid()).isTrue();
        for (AuditCheckpoint altered : List.of(
                new AuditCheckpoint(c.rowId() - 1, c.rowHash(), c.takenAt(), c.seal()),
                new AuditCheckpoint(c.rowId(), "0".repeat(64), c.takenAt(), c.seal()),
                new AuditCheckpoint(c.rowId(), c.rowHash(), c.takenAt().plusMillis(1), c.seal()))) {
            assertThat(admin.verify(ADMIN, altered).reason()).contains("altered");
        }
    }

    @Test
    @Evidence(input = "A log written with one key is checked with another", expected = "Invalid at the first row")
    void anotherKeyDoesNotVerifyTheLog() {
        keyedRows(2);
        AuditService other = service("AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=");
        assertThat(new AuditAdminService(logs(), heads(), other, JsonMapper.builder().build(), null, 7).verify(ADMIN, null).firstBrokenId()).isEqualTo(1);
    }

    @Test
    @Evidence(input = "No audit key, text that is not base64, and a 16-byte key", expected = "The system refuses to start with any of them")
    void aMissingOrShortKeyStopsStartup() {
        for (String bad : new String[]{"", "not base64!", "AAECAwQFBgcICQoLDA0ODw=="}) {
            assertThatThrownBy(() -> new AuditMac(bad)).isInstanceOf(IllegalStateException.class).hasMessageContaining("CLINICA_AUDIT_KEY");
        }
    }

    @Test
    @Evidence(input = "RFC 4231 test case 2 computed with the JVM's HMAC-SHA-256, and our method against the JVM's with our key",
            expected = "The published value, and equal values")
    void theHashIsStandardHmacSha256() throws Exception {
        var mac = javax.crypto.Mac.getInstance("HmacSHA256");
        mac.init(new javax.crypto.spec.SecretKeySpec("Jefe".getBytes(), "HmacSHA256"));
        assertThat(java.util.HexFormat.of().formatHex(mac.doFinal("what do ya want for nothing?".getBytes())))
                .isEqualTo("5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843");
        mac.init(new javax.crypto.spec.SecretKeySpec(java.util.Base64.getDecoder().decode(KEY), "HmacSHA256"));
        assertThat(new AuditMac(KEY).hex("abc")).isEqualTo(java.util.HexFormat.of().formatHex(mac.doFinal("abc".getBytes())));
    }
}
