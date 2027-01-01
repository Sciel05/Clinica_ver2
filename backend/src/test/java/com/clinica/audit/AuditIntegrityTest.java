package com.clinica.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.clinica.model.user.Role;
import com.clinica.support.IntegrationTestBase;
import com.clinica.support.TestTotp;
import com.clinica.service.auth.TotpService;
import com.clinica.support.Evidence;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.JsonNode;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

/**
 * docs/SECURITY_SPEC.md 12, tests 9 and 10: the four integrity controls hold, tampering by the schema owner is
 * detected, and no secret reaches the logs or the audit rows.
 */
@ExtendWith(OutputCaptureExtension.class)
class AuditIntegrityTest extends IntegrationTestBase {

    private static final String UPDATE_TRIGGER =
            "CREATE TRIGGER audit_log_no_update BEFORE UPDATE ON audit_log FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'audit_log is append-only'";
    private static final String DELETE_TRIGGER =
            "CREATE TRIGGER audit_log_no_delete BEFORE DELETE ON audit_log FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'audit_log is append-only'";

    @Value("${spring.datasource.url}") String url;
    @Value("${spring.sql.init.username}") String ownerUser;
    @Value("${spring.sql.init.password}") String ownerPassword;

    private void someAuditRows() throws Exception {
        get(rita, "/api/patients");
        post(rita, "/api/patients", "{\"name\":\"Audit Row\",\"age\":20,\"contact\":\"09192220000\"}");
        get(docA, "/api/payments");
    }

    private boolean chainIsValid() throws Exception {
        return body(get(admin, "/api/admin/audit-logs/verify")).get("valid").asBoolean();
    }

    // ---- the four controls --------------------------------------------------------------------------------------

    @Test
    @Evidence(input = "UPDATE, DELETE and DROP on audit_log as clinica_app",
            expected = "MySQL denies all three commands and the rows remain")
    void theApplicationAccountCanOnlyAppendToTheAuditLog() throws Exception {
        someAuditRows();
        assertThatThrownBy(() -> jdbc.update("UPDATE audit_log SET outcome = 'SUCCESS'")).isInstanceOf(DataAccessException.class)
                .rootCause().hasMessageContaining("UPDATE command denied");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM audit_log")).isInstanceOf(DataAccessException.class)
                .rootCause().hasMessageContaining("DELETE command denied");
        assertThatThrownBy(() -> jdbc.execute("DROP TABLE audit_log")).isInstanceOf(DataAccessException.class)
                .rootCause().hasMessageContaining("DROP command denied");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log", Long.class)).isPositive();
    }

    @Test
    @Evidence(input = "UPDATE and DELETE on audit_log as clinica_owner with the triggers in place",
            expected = "Both are refused with 'append-only'")
    void evenTheSchemaOwnerIsStoppedByTheTriggers() throws Exception {
        someAuditRows();
        try (SingleConnectionDataSource owner = new SingleConnectionDataSource(url, ownerUser, ownerPassword, true)) {
            JdbcTemplate asOwner = new JdbcTemplate(owner);
            assertThatThrownBy(() -> asOwner.update("UPDATE audit_log SET outcome = 'SUCCESS'")).hasMessageContaining("append-only");
            assertThatThrownBy(() -> asOwner.update("DELETE FROM audit_log")).hasMessageContaining("append-only");
        }
    }

    @Test
    @Evidence(input = "Owner drops the update trigger and changes the actor of one audit row; admin runs the chain check",
            expected = "Check reports the log invalid and names the edited row; valid again once restored")
    void anEditedRowIsFoundByTheChainCheckAndNamed() throws Exception {
        someAuditRows();
        assertThat(chainIsValid()).as("untouched log").isTrue();
        Long victim = jdbc.queryForObject("SELECT id FROM audit_log WHERE action = 'PATIENT_CREATED' ORDER BY id DESC LIMIT 1", Long.class);
        String original = jdbc.queryForObject("SELECT COALESCE(actor_username, '') FROM audit_log WHERE id = ?", String.class, victim);

        try (SingleConnectionDataSource owner = new SingleConnectionDataSource(url, ownerUser, ownerPassword, true)) {
            JdbcTemplate asOwner = new JdbcTemplate(owner);
            asOwner.execute("DROP TRIGGER audit_log_no_update");
            try {
                asOwner.update("UPDATE audit_log SET actor_username = 'someone-else' WHERE id = ?", victim);
                JsonNode verdict = body(get(admin, "/api/admin/audit-logs/verify"));
                assertThat(verdict.get("valid").asBoolean()).isFalse();
                assertThat(verdict.get("firstBrokenId").asLong()).isEqualTo(victim);
            } finally {
                asOwner.update("UPDATE audit_log SET actor_username = ? WHERE id = ?", original.isEmpty() ? null : original, victim);
                asOwner.execute(UPDATE_TRIGGER);
            }
        }
        assertThat(chainIsValid()).as("restored").isTrue();
    }

    @Test
    @Evidence(input = "Owner drops the delete trigger and deletes the newest audit row; admin runs the chain check",
            expected = "Check reports the log invalid because a row is missing; valid again once restored")
    void aDeletedNewestRowIsFoundToo() throws Exception {
        someAuditRows();
        assertThat(chainIsValid()).isTrue();
        try (SingleConnectionDataSource owner = new SingleConnectionDataSource(url, ownerUser, ownerPassword, true)) {
            JdbcTemplate asOwner = new JdbcTemplate(owner);
            Long last = asOwner.queryForObject("SELECT MAX(id) FROM audit_log", Long.class);
            asOwner.execute("CREATE TEMPORARY TABLE audit_saved AS SELECT * FROM audit_log WHERE id = " + last);
            asOwner.execute("DROP TRIGGER audit_log_no_delete");
            try {
                asOwner.update("DELETE FROM audit_log WHERE id = ?", last);
                JsonNode verdict = body(get(admin, "/api/admin/audit-logs/verify"));
                assertThat(verdict.get("valid").asBoolean()).isFalse();
                assertThat(verdict.get("reason").asText()).contains("missing");
            } finally {
                asOwner.execute("INSERT INTO audit_log SELECT * FROM audit_saved");
                asOwner.execute(DELETE_TRIGGER);
                asOwner.execute("DROP TEMPORARY TABLE audit_saved");
            }
        }
        assertThat(chainIsValid()).as("restored").isTrue();
    }

    @Test
    @Evidence(input = "Admin exports a checkpoint; the owner then deletes the newest rows, including the one it names, and moves the recorded end of the chain back",
            expected = "The plain check still passes (its known limit); the check against the checkpoint fails and names the missing row; valid again once restored")
    void rowsRemovedFromTheEndAreFoundWithACheckpoint() throws Exception {
        someAuditRows();
        String checkpoint = post(admin, "/api/admin/audit-logs/checkpoint", null).andReturn().getResponse().getContentAsString();
        long named = json.readTree(checkpoint).get("rowId").asLong();
        assertThat(body(post(admin, "/api/admin/audit-logs/verify", checkpoint)).get("valid").asBoolean()).isTrue();
        try (SingleConnectionDataSource owner = new SingleConnectionDataSource(url, ownerUser, ownerPassword, true)) {
            JdbcTemplate asOwner = new JdbcTemplate(owner);
            String head = asOwner.queryForObject("SELECT last_hash FROM audit_chain_head", String.class);
            asOwner.execute("CREATE TEMPORARY TABLE audit_saved AS SELECT * FROM audit_log WHERE id >= " + named);
            long lastKept = asOwner.queryForObject("SELECT MAX(id) FROM audit_log WHERE id < ?", Long.class, named);
            asOwner.execute("DROP TRIGGER audit_log_no_delete");
            try {
                asOwner.update("DELETE FROM audit_log WHERE id >= ?", named);
                asOwner.update("UPDATE audit_chain_head SET last_hash = (SELECT row_hash FROM audit_log WHERE id = ?)", lastKept);
                assertThat(chainIsValid()).as("known limit: without a checkpoint this is not seen").isTrue();
                JsonNode verdict = body(post(admin, "/api/admin/audit-logs/verify", checkpoint));
                assertThat(verdict.get("valid").asBoolean()).isFalse();
                assertThat(verdict.get("firstBrokenId").asLong()).isEqualTo(named);
            } finally {
                asOwner.update("DELETE FROM audit_log WHERE id > ?", lastKept);
                asOwner.execute("INSERT INTO audit_log SELECT * FROM audit_saved");
                asOwner.update("UPDATE audit_chain_head SET last_hash = ?", head);
                asOwner.execute(DELETE_TRIGGER);
                asOwner.execute("DROP TEMPORARY TABLE audit_saved");
            }
        }
        assertThat(body(post(admin, "/api/admin/audit-logs/verify", checkpoint)).get("valid").asBoolean()).as("restored").isTrue();
    }

    @Test
    @Evidence(input = "40 patient list requests sent by 8 threads at once",
            expected = "All answer 200, exactly 40 audit rows are added and the chain is valid")
    void simultaneousRequestsDoNotForkTheChain() throws Exception {
        long before = auditCount("PATIENT_LIST_VIEWED");
        var pool = java.util.concurrent.Executors.newFixedThreadPool(8);
        try {
            List<java.util.concurrent.Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < 40; i++) {
                results.add(pool.submit(() -> status(get(rita, "/api/patients"))));
            }
            for (var result : results) {
                assertThat(result.get()).isEqualTo(200);
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(auditCount("PATIENT_LIST_VIEWED") - before).isEqualTo(40);
        assertThat(chainIsValid()).as("40 parallel appends").isTrue();
    }

    // ---- 12.10: no secrets in logs ------------------------------------------------------------------------------

    @Test
    @Evidence(input = "A failed and a successful sign-in, a history entry and a medical background containing known secret text",
            expected = "The application log has none of the long secrets, no audit row has the passwords, code, authenticator secret or clinical text, and session ids are stored only as SHA-256")
    void passwordsCodesSessionIdsAndClinicalTextNeverReachTheLogsOrTheAuditRows(CapturedOutput output) throws Exception {
        byte[] secret = "12345678901234567890".getBytes(StandardCharsets.US_ASCII);
        newEnrolledUser("quiet1", Role.RECEPTIONIST, secret);
        String badPassword = "wrong-SECRETPASS-7788";
        String secretText = "clinical-secret-text-5521";

        mvc.perform(MockMvcRequestBuilders.post("/api/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"quiet1\",\"password\":\"" + badPassword + "\"}"));
        MockHttpSession session = (MockHttpSession) mvc.perform(MockMvcRequestBuilders.post("/api/auth/login").with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"username\":\"quiet1\",\"password\":\"" + PASSWORD + "\"}"))
                .andReturn().getRequest().getSession(false);
        String preAuthSessionId = session.getId();
        clock.advance(Duration.ofSeconds(30));
        String code = TestTotp.code(TotpService.base32(secret), clock.instant(), 0);
        mvc.perform(MockMvcRequestBuilders.post("/api/auth/mfa/verify").with(csrf()).session(session)
                .contentType(MediaType.APPLICATION_JSON).content("{\"code\":\"" + code + "\"}"));
        String signedInSessionId = session.getId();
        post(docA, "/api/patients/" + patient1.getId() + "/history", "{\"entry\":\"" + secretText + "\"}");
        call(docA, HttpMethod.PUT, "/api/patients/" + patient1.getId() + "/medical-background", "{\"background\":\"" + secretText + "\"}");

        for (String secretValue : new String[]{badPassword, PASSWORD, code, secretText, preAuthSessionId, signedInSessionId,
                TotpService.base32(secret)}) {
            // A 6 digit code or a mock session id ("3") appears in any log by chance, so the log is searched for
            // the values long enough to mean something; the audit rows below are searched for all of them.
            if (secretValue.length() >= 12) {
                assertThat(output.getAll()).as("application log, secret of length " + secretValue.length()).doesNotContain(secretValue);
            }
            // session_ref is a 64 character hash that can contain any short digit string by chance, so it is
            // checked on its own below, against the raw session ids only.
            if (secretValue.length() < 6) {
                continue; // a mock session id ("3"): checked against session_ref below instead
            }
            Long hits = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM audit_log WHERE CONCAT_WS(' ', actor_username, target_type, target_id, details, ip_address) LIKE ?",
                    Long.class, "%" + secretValue + "%");
            assertThat(hits).as("audit rows containing a secret of length " + secretValue.length()).isZero();
        }
        for (String rawId : new String[]{preAuthSessionId, signedInSessionId}) {
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE session_ref = ?", Long.class, rawId))
                    .as("a raw session id stored as the session reference").isZero();
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE session_ref IS NOT NULL AND session_ref NOT REGEXP '^[0-9a-f]{64}$'",
                Long.class)).as("session references are SHA-256 hex").isZero();
    }
}
