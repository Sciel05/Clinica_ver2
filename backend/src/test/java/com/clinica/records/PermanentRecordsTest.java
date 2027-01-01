package com.clinica.records;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.clinica.model.appointment.Appointment;
import com.clinica.model.appointment.AppointmentStatus;
import com.clinica.model.patient.MedicalHistoryEntry;
import com.clinica.model.user.User;
import com.clinica.support.Evidence;
import com.clinica.support.IntegrationTestBase;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpMethod;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

/** docs/DECISIONS.md F1 to F6: records are corrected, cancelled or reversed, never overwritten or deleted. */
class PermanentRecordsTest extends IntegrationTestBase {

    private static final String CANCEL = "{\"reason\":\"patient asked\"}";
    private static final String CASH = "{\"amount\":500,\"method\":\"CASH\",\"receivedBy\":\"Somebody Else\"}";

    private ResultActions patch(User as, Appointment a, String action, String body) throws Exception {
        return call(as, HttpMethod.PATCH, "/api/appointments/" + a.getId() + "/" + action, body);
    }

    private ResultActions background(String text) throws Exception {
        return call(docA, HttpMethod.PUT, "/api/patients/" + patient1.getId() + "/medical-background",
                json.writeValueAsString(java.util.Map.of("background", text)));
    }

    private ResultActions reverse(long paymentId, String type) throws Exception {
        return post(rita, "/api/payments/" + paymentId + "/reverse", "{\"type\":\"" + type + "\",\"reason\":\"wrong amount\"}");
    }

    /** A refund needs two people since F8: rita asks, the admin approves. */
    private long requestRefund(long paymentId) throws Exception {
        return body(post(rita, "/api/payments/" + paymentId + "/refund-requests", "{\"reason\":\"wrong amount\"}")).get("id").asLong();
    }

    private ResultActions approve(long refundRequestId) throws Exception {
        return post(admin, "/api/admin/refund-requests/" + refundRequestId + "/approve", null);
    }

    private long pay(Appointment a) throws Exception {
        ResultActions result = post(rita, "/api/appointments/" + a.getId() + "/payment", CASH);
        assertThat(status(result)).isEqualTo(201);
        return body(result).get("id").asLong();
    }

    private ResultActions book(long patientId, LocalTime at, String ailment) throws Exception {
        return post(rita, "/api/appointments", ("{\"patientId\":%d,\"doctorId\":%d,\"appointmentDate\":\"%s\",\"startTime\":\"%s\","
                + "\"ailment\":\"%s\",\"paymentMethod\":\"CASH\"}").formatted(patientId, doctorA.getId(), clinicToday().plusDays(2), at, ailment));
    }

    private String lastDetails(String action) {
        return jdbc.queryForObject("SELECT details FROM audit_log WHERE action = ? ORDER BY id DESC LIMIT 1", String.class, action);
    }

    /** Runs the calls at the same moment and returns their HTTP statuses, sorted. */
    private List<Integer> together(List<Callable<Integer>> calls) throws Exception {
        var pool = Executors.newFixedThreadPool(calls.size());
        try {
            CountDownLatch go = new CountDownLatch(1);
            List<Future<Integer>> results = new ArrayList<>();
            for (Callable<Integer> c : calls) {
                results.add(pool.submit(() -> { go.await(); return c.call(); }));
            }
            go.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> r : results) statuses.add(r.get());
            return statuses.stream().sorted().toList();
        } finally {
            pool.shutdownNow();
        }
    }

    // ---- medical history (F1, F2) ---------------------------------------------------------------------------

    @Test
    @Evidence(input = "Doctor writes a note", expected = "The entry shows the doctor's name and the server time; the row holds the user and doctor ids")
    void aNoteRecordsWhoWroteItAndWhen() throws Exception {
        JsonNode entry = body(post(docA, "/api/patients/" + patient1.getId() + "/history", "{\"entry\":\"note one\"}")).get("medicalHistory").get(0);
        assertThat(entry.get("text").asText()).isEqualTo("note one");
        assertThat(entry.get("author").asText()).isEqualTo(docA.getFullName());
        assertThat(Duration.between(Instant.parse(entry.get("recordedAt").asText()), clock.instant()).abs()).isLessThan(Duration.ofSeconds(1));
        var row = jdbc.queryForMap("SELECT author_user_id, author_doctor_id FROM patient_medical_history WHERE patient_id = ?", patient1.getId());
        assertThat(row.values()).containsExactly(docA.getId(), doctorA.getId());
    }

    @Test
    @Evidence(input = "A patient with an entry saved before authors were recorded", expected = "Author 'Unknown' and no time; nothing is invented")
    void anOldEntryShowsAnUnknownAuthorAndNoTime() throws Exception {
        patient1.addHistoryEntry(new MedicalHistoryEntry("old note", null, null, null, null));
        patients.save(patient1);
        JsonNode entry = body(get(docA, "/api/patients/" + patient1.getId())).get("medicalHistory").get(0);
        assertThat(entry.get("author").asText()).isEqualTo("Unknown");
        assertThat(entry.get("recordedAt").isNull()).isTrue();
    }

    @Test
    @Evidence(input = "Doctor sets the background, corrects it twice, then sends the same text again and a blank one",
            expected = "All three versions stay, only the last is current; 400 for the repeat and the blank")
    void correctingTheBackgroundKeepsEveryEarlierVersion() throws Exception {
        background("no allergies");
        background("allergic to penicillin");
        JsonNode history = body(background("allergic to penicillin and aspirin")).get("medicalHistory");
        assertThat(history).hasSize(3);
        assertThat(history.get(0).get("text").asText()).isEqualTo("no allergies");
        assertThat(history.get(1).get("text").asText()).isEqualTo("allergic to penicillin");
        assertThat(List.of(history.get(0).get("current").asBoolean(), history.get(1).get("current").asBoolean(),
                history.get(2).get("current").asBoolean())).containsExactly(false, false, true);
        assertThat(status(background("allergic to penicillin and aspirin"))).isEqualTo(400);
        assertThat(status(background("  "))).isEqualTo(400);
    }

    @Test
    @Evidence(input = "UPDATE and DELETE on medical history, DELETE on patients, appointments and payments, as clinica_app",
            expected = "MySQL denies all five commands")
    void theApplicationAccountCannotEraseRecords() {
        for (String sql : List.of("UPDATE patient_medical_history SET entry = 'x'", "DELETE FROM patient_medical_history",
                "DELETE FROM patients", "DELETE FROM appointments", "DELETE FROM payments")) {
            assertThatThrownBy(() -> jdbc.update(sql)).as(sql).isInstanceOf(DataAccessException.class)
                    .rootCause().hasMessageContaining("command denied");
        }
    }

    // ---- cancelling (F3) -------------------------------------------------------------------------------------

    @Test
    @Evidence(input = "Receptionist cancels a visit with a reason, cancels it again, and sends a blank reason for another",
            expected = "200 and the row stays as CANCELLED with reason, time and user; then 400 and 400; the reason text is not in the audit log")
    void cancellingKeepsTheVisitAndRecordsWhy() throws Exception {
        JsonNode cancelled = body(patch(rita, apptA1, "cancel", CANCEL));
        assertThat(cancelled.get("status").asText()).isEqualTo("CANCELLED");
        assertThat(cancelled.get("cancelReason").asText()).isEqualTo("patient asked");
        assertThat(jdbc.queryForMap("SELECT cancelled_by, cancelled_at IS NOT NULL AS timed FROM appointments WHERE id = ?", apptA1.getId()).values())
                .containsExactly(rita.getId(), 1L);
        assertThat(lastDetails("APPOINTMENT_CANCELLED")).doesNotContain("patient asked");
        assertThat(status(patch(rita, apptA1, "cancel", CANCEL))).isEqualTo(400);
        assertThat(status(patch(rita, apptB2, "cancel", "{\"reason\":\" \"}"))).isEqualTo(400);
    }

    @Test
    @Evidence(input = "DELETE /api/appointments/{id} as receptionist", expected = "403 and the appointment still exists")
    void thereIsNoWayToDeleteAnAppointment() throws Exception {
        assertThat(status(call(rita, HttpMethod.DELETE, "/api/appointments/" + apptA1.getId(), null))).isEqualTo(403);
        assertThat(appointments.existsById(apptA1.getId())).isTrue();
    }

    @Test
    @Evidence(input = "Book a slot, cancel it, book the same slot again, cancel and book once more",
            expected = "Every booking answers 201 and the cancelled visits stay on record")
    void aCancelledSlotCanBeBookedAgain() throws Exception {
        for (int i = 0; i < 3; i++) {
            ResultActions booked = book(patient1.getId(), LocalTime.of(10, 0), "cough");
            assertThat(status(booked)).as("booking " + i).isEqualTo(201);
            Appointment a = appointments.findById(body(booked).get("id").asLong()).orElseThrow();
            if (i < 2) assertThat(status(patch(rita, a, "cancel", CANCEL))).isEqualTo(200);
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM appointments WHERE status = 'CANCELLED'", Long.class)).isEqualTo(2);
    }

    @Test
    @Evidence(input = "Two patients booked into the same slot of one doctor at the same moment, five times",
            expected = "Each time exactly one 201 and one 409, and one active visit per slot")
    void twoBookingsForOneSlotAtTheSameMomentGiveOneVisit() throws Exception {
        for (int i = 0; i < 5; i++) {
            LocalTime at = LocalTime.of(9 + i, 0);
            assertThat(together(List.of(() -> status(book(patient1.getId(), at, "cough")), () -> status(book(patient3.getId(), at, "cough")))))
                    .as("round " + i).containsExactly(201, 409);
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM appointments WHERE appointment_date = ?", Long.class, clinicToday().plusDays(2))).isEqualTo(5);
    }

    @Test
    @Evidence(input = "One visit cancelled 10 minutes after booking, another 2 hours after booking",
            expected = "Audit rows say soonAfterBooking true, then false")
    void aVisitCancelledSoonAfterBookingIsFlagged() throws Exception {
        for (int minutes : new int[]{10, 120}) {
            long id = body(book(patient1.getId(), LocalTime.of(10, 0), "cough")).get("id").asLong();
            clock.advance(Duration.ofMinutes(minutes));
            patch(rita, appointments.findById(id).orElseThrow(), "cancel", CANCEL);
            assertThat(json.readTree(lastDetails("APPOINTMENT_CANCELLED")).get("soonAfterBooking").asBoolean()).isEqualTo(minutes == 10);
        }
    }

    @Test
    @Evidence(input = "Booking with a new visit reason, then another with the same reason",
            expected = "First audit row names the field 'ailment', second does not; neither holds the text")
    void bookingAuditsThatTheAilmentChangedButNotItsText() throws Exception {
        book(patient1.getId(), LocalTime.of(10, 0), "very-private-reason");
        assertThat(lastDetails("APPOINTMENT_BOOKED")).contains("ailment").doesNotContain("very-private-reason");
        book(patient1.getId(), LocalTime.of(11, 0), "very-private-reason");
        assertThat(lastDetails("APPOINTMENT_BOOKED")).doesNotContain("ailment");
    }

    // ---- completing (F5) -------------------------------------------------------------------------------------

    @Test
    @Evidence(input = "Complete a visit one minute before its start, at its start, and a cancelled one", expected = "400, 200, 400")
    void aVisitCannotBeCompletedBeforeItStarts() throws Exception {
        long id = body(book(patient1.getId(), LocalTime.of(10, 0), "cough")).get("id").asLong();
        Appointment visit = appointments.findById(id).orElseThrow();
        Instant start = visit.getAppointmentDate().atTime(visit.getStartTime()).atZone(java.time.ZoneId.of("Asia/Manila")).toInstant();
        clock.set(start.minusSeconds(60));
        assertThat(status(patch(docA, visit, "complete", null))).isEqualTo(400);
        clock.set(start);
        assertThat(status(patch(docA, visit, "complete", null))).isEqualTo(200);
        patch(rita, apptB2, "cancel", CANCEL);
        assertThat(status(patch(rita, apptB2, "complete", null))).isEqualTo(400);
    }

    // ---- payments (F6) ---------------------------------------------------------------------------------------

    @Test
    @Evidence(input = "Cash payment whose typed receiver is not the signed-in receptionist", expected = "The payment also stores the signed-in user")
    void aPaymentStoresTheSignedInReceptionist() throws Exception {
        patch(rita, apptA1, "complete", null);
        long id = pay(apptA1);
        JsonNode payment = body(get(rita, "/api/payments")).get(0);
        assertThat(payment.get("receivedBy").asText()).isEqualTo("Somebody Else");
        assertThat(payment.get("recordedBy").asText()).isEqualTo(rita.getFullName());
        assertThat(jdbc.queryForObject("SELECT recorded_by FROM payments WHERE id = ?", Long.class, id)).isEqualTo(rita.getId());
    }

    @Test
    @Evidence(input = "Void a payment, void it again, pay again, refund that, then cancel the visit",
            expected = "Original rows stay with amount, reason, user and time; second void 409; a new payment is accepted; cancel works only after the refund")
    void aPaymentIsReversedNotDeleted() throws Exception {
        patch(rita, apptA1, "complete", null);
        long first = pay(apptA1);
        assertThat(status(patch(rita, apptA1, "cancel", CANCEL))).as("still paid").isEqualTo(409);
        JsonNode voided = body(reverse(first, "VOID"));
        assertThat(voided.get("status").asText()).isEqualTo("VOID");
        assertThat(voided.get("amount").asDouble()).isEqualTo(500);
        assertThat(voided.get("reversalReason").asText()).isEqualTo("wrong amount");
        assertThat(voided.get("reversedBy").asText()).isEqualTo(rita.getFullName());
        assertThat(voided.get("reversedAt").isNull()).isFalse();
        assertThat(status(reverse(first, "VOID"))).isEqualTo(409);
        assertThat(appointments.findById(apptA1.getId()).orElseThrow().getStatus()).isEqualTo(AppointmentStatus.COMPLETED);

        long second = pay(apptA1);
        assertThat(body(approve(requestRefund(second))).get("status").asText()).isEqualTo("APPROVED");
        assertThat(jdbc.queryForObject("SELECT status FROM payments WHERE id = ?", String.class, second)).isEqualTo("REFUNDED");
        assertThat(status(patch(rita, apptA1, "cancel", CANCEL))).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM payments WHERE appointment_id = ?", Long.class, apptA1.getId())).isEqualTo(2);
    }

    @Test
    @Evidence(input = "The same payment sent twice at once, then the same refund approval sent twice at once",
            expected = "201 and 409, then 200 and 409; one payment row and one refund audit row")
    void repeatedSubmissionsCountOnce() throws Exception {
        patch(rita, apptA1, "complete", null);
        Callable<Integer> payment = () -> status(post(rita, "/api/appointments/" + apptA1.getId() + "/payment", CASH));
        assertThat(together(List.of(payment, payment))).containsExactly(201, 409);
        long id = jdbc.queryForObject("SELECT id FROM payments WHERE appointment_id = ?", Long.class, apptA1.getId());
        long before = auditCount("REFUND_APPROVED");
        long refund = requestRefund(id);
        assertThat(together(List.of(() -> status(approve(refund)), () -> status(approve(refund))))).containsExactly(200, 409);
        assertThat(auditCount("REFUND_APPROVED") - before).isEqualTo(1);
    }
}
