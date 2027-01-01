package com.clinica.database;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.clinica.model.user.Role;
import com.clinica.model.user.User;
import com.clinica.service.admin.UnlinkedDoctorAccountDisabler;
import com.clinica.support.Evidence;
import com.clinica.support.IntegrationTestBase;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

/** docs/SECURITY_SPEC.md 9.1: the database itself refuses an enabled DOCTOR account with no linked doctor. */
class DoctorAccountRuleTest extends IntegrationTestBase {

    @Autowired UnlinkedDoctorAccountDisabler disabler;
    @Value("${spring.datasource.url}") String url;
    @Value("${spring.sql.init.username}") String ownerUser;
    @Value("${spring.sql.init.password}") String ownerPassword;

    /** Plain SQL, so none of the application's own checks are involved. */
    private void insert(String username, String role, Long doctorId, boolean enabled) {
        jdbc.update("INSERT INTO users (username, full_name, password_hash, role, doctor_id, enabled, created_at, updated_at) "
                + "VALUES (?, 'Direct Insert', REPEAT('x', 60), ?, ?, ?, NOW(3), NOW(3))", username, role, doctorId, enabled);
    }

    private static void refused(ThrowingCallable statement) {
        assertThatThrownBy(statement).isInstanceOf(DataAccessException.class).hasMessageContaining("chk_users_role");
    }

    @Test
    @Evidence(input = "SQL INSERT of an enabled DOCTOR account with no doctor_id",
            expected = "MySQL refuses it (chk_users_role) and no account is created")
    void aDirectInsertOfAnEnabledUnlinkedDoctorAccountFails() {
        refused(() -> insert("baddoc", "DOCTOR", null, true));
        assertThat(users.existsByUsername("baddoc")).isFalse();
    }

    @Test
    @Evidence(input = "SQL UPDATEs that clear a doctor's link, turn a receptionist into an unlinked doctor, and enable an unlinked doctor account",
            expected = "MySQL refuses all three and the accounts are unchanged")
    void aDirectUpdateCannotCreateOneEither() {
        insert("offdoc", "DOCTOR", null, false);
        refused(() -> jdbc.update("UPDATE users SET doctor_id = NULL WHERE id = ?", docA.getId()));
        refused(() -> jdbc.update("UPDATE users SET role = 'DOCTOR' WHERE id = ?", rita.getId()));
        refused(() -> jdbc.update("UPDATE users SET enabled = TRUE WHERE username = 'offdoc'"));
        assertThat(users.findById(docA.getId()).orElseThrow().getDoctorId()).isEqualTo(doctorA.getId());
        assertThat(users.findById(rita.getId()).orElseThrow().getRole()).isEqualTo(Role.RECEPTIONIST);
    }

    @Test
    @Evidence(input = "SQL INSERT and UPDATE of a disabled unlinked doctor, an enabled linked doctor and a receptionist",
            expected = "All accepted with their roles unchanged")
    void validAccountsAreStillAccepted() {
        insert("disableddoc", "DOCTOR", null, false);
        insert("linkeddoc", "DOCTOR", newDoctor("Dr. Linked", "09170000010").getId(), true);
        insert("desk2", "RECEPTIONIST", null, true);
        assertThat(jdbc.update("UPDATE users SET failed_attempts = 1 WHERE username IN ('disableddoc', 'linkeddoc', 'desk2')"))
                .isEqualTo(3);
        assertThat(jdbc.queryForList("SELECT role FROM users WHERE username IN ('disableddoc', 'linkeddoc', 'desk2') ORDER BY username",
                String.class)).containsExactly("RECEPTIONIST", "DOCTOR", "DOCTOR");
    }

    @Test
    @Evidence(input = "Delete a doctor who has an account, once through the API and once with SQL",
            expected = "Both succeed; through the API the account is disabled and unlinked")
    void deletingADoctorWithAnAccountStillWorks() throws Exception {
        var viaApi = newDoctor("Dr. Api", "09170000011");
        User apiAccount = newUser("docapi", Role.DOCTOR, viaApi.getId());
        assertThat(status(call(rita, HttpMethod.DELETE, "/api/doctors/" + viaApi.getId(), null))).isEqualTo(204);
        User after = users.findById(apiAccount.getId()).orElseThrow();
        assertThat(after.isEnabled()).isFalse();
        assertThat(after.getDoctorId()).isNull();

        var viaSql = newDoctor("Dr. Sql", "09170000012");
        newUser("docsql", Role.DOCTOR, viaSql.getId());
        assertThat(jdbc.update("DELETE FROM doctors WHERE id = ?", viaSql.getId())).isEqualTo(1);
    }

    @Test
    @Evidence(input = "Admin enables a disabled doctor account with no doctor record",
            expected = "400 with the reason, and the account stays disabled")
    void anAdminCannotEnableAnUnlinkedDoctorAccountAndIsToldWhy() throws Exception {
        insert("offdoc", "DOCTOR", null, false);
        Long id = jdbc.queryForObject("SELECT id FROM users WHERE username = 'offdoc'", Long.class);
        var result = post(admin, "/api/admin/users/" + id + "/enable", null);
        assertThat(status(result)).isEqualTo(400);
        assertThat(body(result).get("message").asText()).isEqualTo("A doctor account must be linked to a doctor record.");
        assertThat(users.findById(id).orElseThrow().isEnabled()).isFalse();
    }

    @Test
    @Evidence(input = "Doctor deleted with SQL, leaving an enabled unlinked account; the startup step runs twice",
            expected = "Account disabled, linked accounts untouched, exactly one USER_DISABLED audit row")
    void startupDisablesAnAccountLeftUnlinkedAndAuditsIt() {
        var gone = newDoctor("Dr. Gone", "09170000013");
        User left = newUser("docgone", Role.DOCTOR, gone.getId());
        jdbc.update("DELETE FROM doctors WHERE id = ?", gone.getId()); // clears the link, leaves the account enabled
        long before = lastAuditId();

        disabler.run(null);
        disabler.run(null); // nothing left to do the second time

        assertThat(users.findById(left.getId()).orElseThrow().isEnabled()).isFalse();
        assertThat(users.findById(docA.getId()).orElseThrow().isEnabled()).as("a linked account is left alone").isTrue();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE id > ? AND action = 'USER_DISABLED' AND target_id = ?",
                Integer.class, before, left.getId().toString())).isEqualTo(1);
    }

    @Test
    @Evidence(input = "schema.sql run again on a database in use, then a bad SQL INSERT",
            expected = "No error, accounts kept, and the bad INSERT is still refused")
    void theSchemaScriptCanRunAgainAndKeepsTheRule() {
        try (SingleConnectionDataSource owner = new SingleConnectionDataSource(url, ownerUser, ownerPassword, true)) {
            new ResourceDatabasePopulator(new ClassPathResource("schema.sql")).execute(owner);
        }
        refused(() -> insert("baddoc", "DOCTOR", null, true));
        assertThat(users.count()).as("accounts are kept").isEqualTo(4);
    }
}
