package com.clinica.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;

import com.clinica.service.audit.AuditService;
import com.clinica.support.Evidence;
import com.clinica.support.IntegrationTestBase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** docs/SECURITY_SPEC.md 7.1 and 12 test 9: if the audit row cannot be written, the action does not happen. */
class AuditFailClosedTest extends IntegrationTestBase {

    @MockitoSpyBean AuditService audit;
    @Autowired com.clinica.service.access.CareLink careLink;

    @AfterEach
    void healAuditService() {
        reset(audit);
    }

    @Test
    @Evidence(input = "Receptionist creates a patient while the audit write is made to fail",
            expected = "500 and the patient is not saved")
    void aChangeIsRolledBackWhenItsAuditRowFails() throws Exception {
        long patientsBefore = patients.count();
        doThrow(new IllegalStateException("audit store down")).when(audit)
                .record(eq("PATIENT_CREATED"), any(), any(), any(), any(), any());

        int status = status(post(rita, "/api/patients", "{\"name\":\"Ghost Patient\",\"age\":20,\"contact\":\"09193330000\"}"));

        assertThat(status).isEqualTo(500);
        assertThat(patients.count()).as("the patient must not exist").isEqualTo(patientsBefore);
    }

    @Test
    @Evidence(input = "Receptionist lists patients while the audit write is made to fail",
            expected = "500 and no patient data in the response")
    void aReadReturnsNoDataWhenItsAuditRowFails() throws Exception {
        doThrow(new IllegalStateException("audit store down")).when(audit)
                .record(eq("PATIENT_LIST_VIEWED"), any(), any(), any(), any(), any());

        var result = get(rita, "/api/patients");

        assertThat(status(result)).isEqualTo(500);
        assertThat(result.andReturn().getResponse().getContentAsString()).doesNotContain("Pia Garcia");
    }

    @Test
    @Evidence(input = "Admin approves erasing a record while the audit write is made to fail",
            expected = "500; the record is not erased and the request is still waiting")
    void anErasureIsRolledBackWhenItsAuditRowFails() throws Exception {
        jdbc.update("UPDATE appointments SET appointment_date = appointment_date - INTERVAL 10 YEAR WHERE patient_id = ?", patient1.getId());
        assertThat(status(post(rita, "/api/patients/" + patient1.getId() + "/disposal-requests", "{\"reason\":\"old\"}"))).isEqualTo(204);
        Long request = jdbc.queryForObject("SELECT MAX(id) FROM disposal_requests", Long.class);
        doThrow(new IllegalStateException("audit store down")).when(audit)
                .record(eq("DISPOSAL_APPROVED"), any(), any(), any(), any(), any());

        assertThat(status(post(admin, "/api/admin/disposal-requests/" + request + "/approve", null))).isEqualTo(500);
        assertThat(jdbc.queryForObject("SELECT name FROM patients WHERE id = ?", String.class, patient1.getId())).isEqualTo("Pia Garcia");
        assertThat(jdbc.queryForObject("SELECT status FROM disposal_requests WHERE id = ?", String.class, request)).isEqualTo("PENDING");
    }

    @Test
    @Evidence(input = "Admin disables an account while the audit write is made to fail",
            expected = "500 and the account stays enabled")
    void anAdminChangeIsRolledBackToo() throws Exception {
        doThrow(new IllegalStateException("audit store down")).when(audit)
                .record(eq("USER_DISABLED"), any(), any(), any(), any(), any());

        assertThat(status(post(admin, "/api/admin/users/" + rita.getId() + "/disable", null))).isEqualTo(500);
        assertThat(users.findById(rita.getId()).orElseThrow().isEnabled()).as("account still enabled").isTrue();
    }
}
