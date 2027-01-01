package com.clinica.records;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.clinica.model.user.Role;
import com.clinica.model.user.User;
import com.clinica.support.Evidence;
import com.clinica.support.IntegrationTestBase;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpMethod;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

/**
 * docs/DECISIONS.md F12: records are listed 7 years after the last consultation and erased only when a receptionist
 * asks, a different person approves, and no legal hold is on them. Patient 1 starts with one paid visit long ago.
 */
class RetentionTest extends IntegrationTestBase {

    private long p1;

    @BeforeEach
    void anOldRecord() throws Exception {
        p1 = patient1.getId();
        post(docA, "/api/patients/" + p1 + "/history", "{\"entry\":\"old clinical note\"}");
        call(docA, HttpMethod.PATCH, "/api/appointments/" + apptA1.getId() + "/complete", null);
        post(rita, "/api/appointments/" + apptA1.getId() + "/payment", "{\"amount\":500,\"method\":\"CASH\",\"receivedBy\":\"Rita\"}");
        ownerJdbc.update("UPDATE patient_medical_history SET recorded_at = '2015-01-05 03:00:00'");
        lastVisit(limit().minusDays(1));
    }

    /** A last consultation on this day is exactly 7 years ago. */
    private LocalDate limit() {
        return clinicToday().minusYears(7);
    }

    private void lastVisit(LocalDate date) {
        jdbc.update("UPDATE appointments SET appointment_date = ? WHERE id = ?", date, apptA1.getId());
    }

    private JsonNode overview(User as) throws Exception {
        ResultActions result = get(as, as.getRole() == Role.ADMIN ? "/api/admin/retention" : "/api/retention");
        assertThat(status(result)).isEqualTo(200);
        return body(result);
    }

    private List<Long> due() throws Exception {
        List<Long> ids = new ArrayList<>();
        overview(rita).get("due").forEach(r -> ids.add(r.get("patientId").asLong()));
        return ids;
    }

    private ResultActions request(User as) throws Exception {
        return post(as, "/api/patients/" + p1 + "/disposal-requests", "{\"reason\":\"yearly review\"}");
    }

    private long requested() throws Exception {
        ResultActions result = request(rita);
        assertThat(status(result)).isEqualTo(204);
        return jdbc.queryForObject("SELECT MAX(id) FROM disposal_requests", Long.class);
    }

    private int decide(User as, long requestId, String decision) throws Exception {
        return status(post(as, "/api/admin/disposal-requests/" + requestId + "/" + decision, null));
    }

    private long holdPlaced() throws Exception {
        assertThat(status(post(rita, "/api/patients/" + p1 + "/legal-hold", "{\"reason\":\"court case\"}"))).isEqualTo(204);
        return jdbc.queryForObject("SELECT MAX(id) FROM legal_holds", Long.class);
    }

    private int notes() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM patient_medical_history WHERE patient_id = ?", Integer.class, p1);
    }

    private void assertIntact() {
        assertThat(notes()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT name FROM patients WHERE id = ?", String.class, p1)).isEqualTo("Pia Garcia");
    }

    // ---- what is listed --------------------------------------------------------------------------------------

    @Test
    @Evidence(input = "Last consultation exactly 7 years ago, then one day earlier", expected = "Not listed, then listed")
    void aRecordIsListedOnceSevenYearsHavePassed() throws Exception {
        lastVisit(limit());
        assertThat(due()).isEmpty();
        lastVisit(limit().minusDays(1));
        assertThat(due()).containsExactly(p1);
    }

    @Test
    @Evidence(input = "A first visit 10 years ago and another 1 year ago; then the newer one is cancelled; then a visit is booked for the future",
            expected = "Not listed, listed, not listed: the last consultation counts, not the first visit")
    void sevenYearsCountFromTheLastConsultation() throws Exception {
        lastVisit(clinicToday().minusYears(10));
        long newer = newAppointment(patient1, doctorB, LocalTime.of(10, 0)).getId();
        jdbc.update("UPDATE appointments SET appointment_date = ?, status = 'COMPLETED' WHERE id = ?", clinicToday().minusYears(1), newer);
        assertThat(due()).isEmpty();
        jdbc.update("UPDATE appointments SET status = 'CANCELLED', cancelled_at = NOW(3), cancel_reason = 'x' WHERE id = ?", newer);
        assertThat(due()).containsExactly(p1);
        long next = newAppointment(patient1, doctorB, LocalTime.of(11, 0)).getId();
        jdbc.update("UPDATE appointments SET appointment_date = ? WHERE id = ?", clinicToday().plusDays(3), next);
        assertThat(due()).isEmpty();
    }

    @Test
    @Evidence(input = "An old visit, but a note written last month", expected = "Not listed")
    void aLaterNoteKeepsTheRecord() throws Exception {
        ownerJdbc.update("UPDATE patient_medical_history SET recorded_at = NOW(3) - INTERVAL 1 MONTH");
        assertThat(due()).isEmpty();
        assertThat(status(request(rita))).isEqualTo(409);
    }

    @Test
    @Evidence(input = "The receptionist and the admin open the list", expected = "The receptionist sees the name; the admin sees only the record number")
    void theAdminSeesNoPatientName() throws Exception {
        requested();
        holdPlaced();
        assertThat(overview(rita).toString()).contains("Pia Garcia");
        assertThat(overview(admin).toString()).contains("\"patientId\":" + p1).doesNotContain("Pia Garcia");
    }

    @Test
    @Evidence(input = "The clock moves 30 years ahead and nobody does anything", expected = "Every record is still there")
    void nothingIsErasedAutomatically() throws Exception {
        clock.advance(Duration.ofDays(30 * 365));
        assertThat(due()).contains(p1);
        assertIntact();
    }

    // ---- two people ------------------------------------------------------------------------------------------

    @Test
    @Evidence(input = "Receptionist requests, admin approves", expected = "Untouched until approval; then notes, name, contact and visit reason are gone and the payment stays")
    void approvalErasesTheRecord() throws Exception {
        long id = requested();
        assertIntact();
        assertThat(decide(admin, id, "approve")).isEqualTo(204);

        assertThat(notes()).isZero();
        var patient = jdbc.queryForMap("SELECT * FROM patients WHERE id = ?", p1);
        assertThat(patient.toString()).doesNotContain("Pia", "0918", "cough");
        assertThat(patient.get("erased_at")).isNotNull();
        assertThat(jdbc.queryForObject("SELECT ailment FROM appointments WHERE id = ?", String.class, apptA1.getId())).isNull();
        assertThat(jdbc.queryForObject("SELECT amount FROM payments WHERE appointment_id = ?", Integer.class, apptA1.getId())).isEqualTo(500);
        assertThat(due()).isEmpty();
        assertThat(jdbc.queryForObject("SELECT details FROM audit_log WHERE action = 'DISPOSAL_APPROVED' ORDER BY id DESC LIMIT 1", String.class))
                .contains("rita");
    }

    @Test
    @Evidence(input = "The requester becomes an admin and decides; the admin asks for a disposal", expected = "403 for approving and rejecting, 403 for the request; the record is untouched")
    void onePersonCannotDoBoth() throws Exception {
        long id = requested();
        jdbc.update("UPDATE users SET role = 'ADMIN' WHERE id = ?", rita.getId());
        User promoted = users.findById(rita.getId()).orElseThrow();
        assertThat(decide(promoted, id, "approve")).isEqualTo(403);
        assertThat(decide(promoted, id, "reject")).isEqualTo(403);
        assertThat(status(request(admin))).isEqualTo(403);
        assertIntact();
    }

    @Test
    @Evidence(input = "A request with no reason, a second request, a rejection, a decision on a decided request, a new request",
            expected = "400, 409, 204, 409, 204; the record is untouched")
    void aRejectedRequestChangesNothing() throws Exception {
        assertThat(status(post(rita, "/api/patients/" + p1 + "/disposal-requests", "{\"reason\":\" \"}"))).isEqualTo(400);
        long id = requested();
        assertThat(status(request(rita))).isEqualTo(409);
        assertThat(decide(admin, id, "reject")).isEqualTo(204);
        assertThat(decide(admin, id, "approve")).isEqualTo(409);
        assertIntact();
        requested();
    }

    @Test
    @Evidence(input = "A record with a recent consultation is requested; a visit is booked between request and approval", expected = "409 both times and the record is untouched")
    void aRecordStillInUseCannotBeErased() throws Exception {
        long id = requested();
        newAppointment(patient1, doctorB, LocalTime.of(10, 0));
        assertThat(decide(admin, id, "approve")).isEqualTo(409);
        assertThat(decide(admin, id, "reject")).isEqualTo(204);
        assertThat(status(request(rita))).isEqualTo(409);
        assertIntact();
    }

    @Test
    @Evidence(input = "Two admins approve the same request at the same moment", expected = "One 204 and one 409")
    void simultaneousApprovalsEraseOnce() throws Exception {
        long id = requested();
        User second = newUser("admin2", Role.ADMIN, null);
        try (var pool = Executors.newFixedThreadPool(2)) {
            List<Callable<Integer>> both = List.of(() -> decide(admin, id, "approve"), () -> decide(second, id, "approve"));
            List<Integer> results = new ArrayList<>();
            for (var f : pool.invokeAll(both)) results.add(f.get());
            assertThat(results).containsExactlyInAnyOrder(204, 409);
        }
    }

    @Test
    @Evidence(input = "A new visit is being saved while the approval is already running and waiting for the record", expected = "409: the approval sees the new visit and erases nothing")
    void aVisitBookedDuringTheApprovalSavesTheRecord() throws Exception {
        long id = requested();
        try (var booking = jdbc.getDataSource().getConnection(); var pool = Executors.newSingleThreadExecutor()) {
            booking.setAutoCommit(false);
            try (var statement = booking.createStatement()) {
                statement.execute("SELECT id FROM patients WHERE id = " + p1 + " FOR UPDATE");
                var approval = pool.submit(() -> decide(admin, id, "approve"));
                Thread.sleep(1500); // the approval has read the request and now waits for the patient
                assertThat(approval.isDone()).isFalse();
                statement.execute("INSERT INTO appointments (patient_id, doctor_id, appointment_date, start_time) VALUES (%d, %d, '%s', '15:00')"
                        .formatted(p1, doctorB.getId(), clinicToday().plusDays(1)));
                booking.commit();
                assertThat(approval.get()).isEqualTo(409);
            }
        }
        assertIntact();
    }

    // ---- legal hold ------------------------------------------------------------------------------------------

    @Test
    @Evidence(input = "A legal hold is placed after a request, then the admin releases it with a reason",
            expected = "Off the list and approval refused (409) while held; back on the list after release")
    void aLegalHoldStopsDisposal() throws Exception {
        long id = requested();
        long hold = holdPlaced();
        assertThat(due()).isEmpty();
        assertThat(decide(admin, id, "approve")).isEqualTo(409);
        assertThat(decide(admin, id, "reject")).isEqualTo(204);
        assertThat(status(request(rita))).isEqualTo(409);
        assertThat(status(post(rita, "/api/patients/" + p1 + "/legal-hold", "{\"reason\":\"again\"}"))).isEqualTo(409);
        assertIntact();

        String release = "/api/admin/legal-holds/" + hold + "/release";
        assertThat(status(post(rita, release, "{\"reason\":\"closed\"}"))).isEqualTo(403);
        assertThat(status(post(admin, release, "{\"reason\":\"\"}"))).isEqualTo(400);
        assertThat(status(post(admin, release, "{\"reason\":\"case closed\"}"))).isEqualTo(204);
        assertThat(status(post(admin, release, "{\"reason\":\"case closed\"}"))).isEqualTo(409);
        assertThat(due()).containsExactly(p1);
    }

    @Test
    @Evidence(input = "A legal hold on a record that is not yet 7 years old", expected = "Accepted: a case can start at any time")
    void aRecentRecordCanBeHeld() throws Exception {
        lastVisit(clinicToday().minusDays(1));
        holdPlaced();
    }

    // ---- the database's own rules ----------------------------------------------------------------------------

    @Test
    @Evidence(input = "The application's account calls the erase procedure for a pending request, a held record, a recent one, and one approved by the requester; it deletes notes directly",
            expected = "MySQL refuses every one")
    void theDatabaseRefusesToEraseOnItsOwn() throws Exception {
        long id = requested();
        String erase = "CALL erase_patient(" + id + ")";
        assertThatThrownBy(() -> jdbc.execute(erase)).as("pending").isInstanceOf(DataAccessException.class);

        jdbc.update("UPDATE disposal_requests SET status = 'APPROVED', decided_by = ?, decided_at = NOW(3) WHERE id = ?", admin.getId(), id);
        long hold = holdPlaced();
        assertThatThrownBy(() -> jdbc.execute(erase)).as("held").isInstanceOf(DataAccessException.class);
        post(admin, "/api/admin/legal-holds/" + hold + "/release", "{\"reason\":\"closed\"}");

        lastVisit(limit().plusDays(2));
        assertThatThrownBy(() -> jdbc.execute(erase)).as("recent").isInstanceOf(DataAccessException.class);
        lastVisit(limit().minusDays(1));
        assertThatThrownBy(() -> jdbc.update("UPDATE disposal_requests SET decided_by = requested_by WHERE id = ?", id))
                .as("one person").isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.execute("DELETE FROM patient_medical_history")).hasStackTraceContaining("DELETE command denied");
        assertIntact();
    }

    // ---- afterwards ------------------------------------------------------------------------------------------

    @Test
    @Evidence(input = "An erased record is listed, edited, restored, booked, held and requested again", expected = "In no patient list, and every attempt is refused")
    void anErasedRecordStaysErased() throws Exception {
        decide(admin, requested(), "approve");
        assertThat(body(get(rita, "/api/patients?archived=true"))).isEmpty();
        assertThat(get(rita, "/api/patients").andReturn().getResponse().getContentAsString()).doesNotContain("\"id\":" + p1 + ",");
        String path = "/api/patients/" + p1;
        assertThat(status(call(rita, HttpMethod.PUT, path, "{\"name\":\"Pia Garcia\",\"age\":30,\"contact\":\"09180000001\"}"))).isEqualTo(404);
        assertThat(status(call(rita, HttpMethod.PATCH, path + "/restore", null))).isEqualTo(404);
        assertThat(status(post(rita, "/api/appointments", "{\"patientId\":%d,\"doctorId\":%d,\"appointmentDate\":\"%s\",\"startTime\":\"13:00\",\"paymentMethod\":\"CASH\"}"
                .formatted(p1, doctorB.getId(), LocalDate.now().plusDays(3))))).isBetween(400, 404);
        assertThat(status(request(rita))).isEqualTo(404);
        assertThat(status(post(rita, path + "/legal-hold", "{\"reason\":\"late\"}"))).isEqualTo(404);
    }

    @Test
    @Evidence(input = "A request, a blocked second one, a hold and a review", expected = "Each is logged, and no reason or patient name is in the log")
    void everyStepIsLoggedWithoutPatientDetails() throws Exception {
        long before = lastAuditId();
        requested();
        request(rita);
        holdPlaced();
        post(admin, "/api/admin/retention/review", null);
        assertThat(jdbc.queryForList("SELECT CONCAT(action, ' ', outcome) FROM audit_log WHERE id > ? ORDER BY id", String.class, before))
                .containsExactly("DISPOSAL_REQUESTED SUCCESS", "DISPOSAL_BLOCKED DENIED", "LEGAL_HOLD_PLACED SUCCESS", "RETENTION_REVIEWED SUCCESS");
        assertThat(jdbc.queryForList("SELECT COALESCE(details, '') FROM audit_log WHERE id > ?", String.class, before).toString())
                .doesNotContain("Pia", "yearly review", "court case");
    }

    @Test
    @Evidence(input = "The admin records a review; the clock moves 364 days, then 2 more", expected = "Not due, then due again")
    void theListIsReviewedEveryYear() throws Exception {
        assertThat(status(post(admin, "/api/admin/retention/review", null))).isEqualTo(204);
        clock.advance(Duration.ofDays(364));
        assertThat(overview(admin).get("reviewDue").asBoolean()).isFalse();
        clock.advance(Duration.ofDays(2));
        assertThat(overview(admin).get("reviewDue").asBoolean()).isTrue();
    }
}
