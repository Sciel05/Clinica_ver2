package com.clinica.records;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.clinica.model.user.Role;
import com.clinica.model.user.User;
import com.clinica.support.Evidence;
import com.clinica.support.IntegrationTestBase;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpMethod;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

/** docs/DECISIONS.md F8: one person requests a refund, a different one decides it. */
class RefundApprovalTest extends IntegrationTestBase {

    private static final String REASON = "{\"reason\":\"charged twice\"}";

    private User reception2;
    private long paymentId; // recorded by rita

    @BeforeEach
    void aPaidVisit() throws Exception {
        reception2 = newUser("remy", Role.RECEPTIONIST, null);
        call(rita, HttpMethod.PATCH, "/api/appointments/" + apptA1.getId() + "/complete", null);
        paymentId = body(post(rita, "/api/appointments/" + apptA1.getId() + "/payment",
                "{\"amount\":500,\"method\":\"CASH\",\"receivedBy\":\"Rita\"}")).get("id").asLong();
    }

    private ResultActions request(User as) throws Exception {
        return post(as, "/api/payments/" + paymentId + "/refund-requests", REASON);
    }

    private long requested(User as) throws Exception {
        ResultActions result = request(as);
        assertThat(status(result)).isEqualTo(201);
        return body(result).get("id").asLong();
    }

    private ResultActions decide(User as, long requestId, String decision) throws Exception {
        return post(as, "/api/admin/refund-requests/" + requestId + "/" + decision, null);
    }

    /** The same person, later made an administrator: the only way today to have recorded or requested, and approve. */
    private User promoted(User user) {
        user.setRole(Role.ADMIN);
        return users.save(user);
    }

    private String requestStatus(long id) {
        return jdbc.queryForObject("SELECT status FROM refund_requests WHERE id = ?", String.class, id);
    }

    private void assertPaymentUnchanged() {
        Map<String, Object> row = jdbc.queryForMap("SELECT status, reversed_at, reversed_by, reversal_reason FROM payments WHERE id = ?", paymentId);
        assertThat(row.get("status")).isEqualTo("PAID");
        assertThat(row.get("reversed_at")).isNull();
        assertThat(row.get("reversed_by")).isNull();
        assertThat(row.get("reversal_reason")).isNull();
        assertThat(jdbc.queryForObject("SELECT status FROM appointments WHERE id = ?", String.class, apptA1.getId())).isEqualTo("PAID");
    }

    private Map<String, Object> lastAudit() {
        return jdbc.queryForMap("SELECT action, outcome, actor_username, details FROM audit_log ORDER BY id DESC LIMIT 1");
    }

    private void assertBlockedIsLogged(String by, String rule) {
        Map<String, Object> row = lastAudit();
        assertThat(row.get("action")).isEqualTo("REFUND_BLOCKED");
        assertThat(row.get("outcome")).isEqualTo("DENIED");
        assertThat(row.get("actor_username")).isEqualTo(by);
        assertThat(row.get("details").toString()).contains(rule);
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

    // ---- the seven required cases -----------------------------------------------------------------------------

    @Test
    @Evidence(input = "1. Receptionist requests a refund", expected = "201, request PENDING, payment unchanged, request logged without the reason text")
    void aRequestIsPendingAndLeavesThePaymentAlone() throws Exception {
        ResultActions result = request(rita);
        assertThat(status(result)).isEqualTo(201);
        JsonNode created = body(result);
        assertThat(created.get("status").asText()).isEqualTo("PENDING");
        assertThat(created.get("requestedBy").asText()).isEqualTo(rita.getFullName());
        assertPaymentUnchanged();
        assertThat(lastAudit().get("action")).isEqualTo("REFUND_REQUESTED");
        assertThat(lastAudit().get("actor_username")).isEqualTo("rita");
        assertThat(lastAudit().get("details").toString()).doesNotContain("charged twice");
        assertThat(body(get(rita, "/api/payments")).get(0).get("refundStatus").asText()).isEqualTo("PENDING");
    }

    @Test
    @Evidence(input = "2. Receptionists call the approve and reject endpoints directly", expected = "403 each, still PENDING, payment unchanged, each attempt logged")
    void aReceptionistCannotDecide() throws Exception {
        long id = requested(rita);
        for (User receptionist : List.of(rita, reception2)) {
            for (String decision : List.of("approve", "reject")) {
                assertThat(status(decide(receptionist, id, decision))).isEqualTo(403);
                assertThat(lastAudit().get("action")).isEqualTo("ACCESS_DENIED");
                assertThat(lastAudit().get("actor_username")).isEqualTo(receptionist.getUsername());
                assertThat(lastAudit().get("details").toString()).contains("/api/admin/refund-requests/" + id + "/" + decision);
            }
        }
        assertThat(requestStatus(id)).isEqualTo("PENDING");
        assertPaymentUnchanged();
    }

    @Test
    @Evidence(input = "3. The requester, since made admin, approves or rejects their own request", expected = "403, still PENDING, payment unchanged, logged")
    void anAdminCannotDecideTheirOwnRequest() throws Exception {
        long id = requested(reception2);
        User remyAdmin = promoted(reception2);
        for (String decision : List.of("approve", "reject")) {
            assertThat(status(decide(remyAdmin, id, decision))).isEqualTo(403);
            assertBlockedIsLogged("remy", "OWN_REQUEST");
        }
        assertThat(requestStatus(id)).isEqualTo("PENDING");
        assertPaymentUnchanged();
    }

    @Test
    @Evidence(input = "4. Someone else requests; the person who recorded the payment, since made admin, approves or rejects", expected = "403, still PENDING, payment unchanged, logged")
    void anAdminCannotDecideOnAPaymentTheyRecorded() throws Exception {
        long id = requested(reception2);
        User ritaAdmin = promoted(rita);
        for (String decision : List.of("approve", "reject")) {
            assertThat(status(decide(ritaAdmin, id, decision))).isEqualTo(403);
            assertBlockedIsLogged("rita", "RECORDED_PAYMENT");
        }
        assertThat(requestStatus(id)).isEqualTo("PENDING");
        assertPaymentUnchanged();
    }

    @Test
    @Evidence(input = "5. A different admin approves", expected = "200, payment REFUNDED, visit COMPLETED, both usernames in one audit entry")
    void aDifferentAdminApproves() throws Exception {
        long id = requested(rita);
        ResultActions result = decide(admin, id, "approve");
        assertThat(status(result)).isEqualTo(200);
        assertThat(body(result).get("status").asText()).isEqualTo("APPROVED");
        assertThat(body(result).get("decidedBy").asText()).isEqualTo(admin.getFullName());

        JsonNode payment = body(get(rita, "/api/payments")).get(0);
        assertThat(payment.get("status").asText()).isEqualTo("REFUNDED");
        assertThat(payment.get("amount").asDouble()).isEqualTo(500);
        assertThat(payment.get("reversedBy").asText()).isEqualTo(admin.getFullName());
        assertThat(payment.get("reversalReason").asText()).isEqualTo("charged twice");
        assertThat(jdbc.queryForObject("SELECT status FROM appointments WHERE id = ?", String.class, apptA1.getId())).isEqualTo("COMPLETED");

        Map<String, Object> log = jdbc.queryForMap("SELECT actor_username, outcome, details FROM audit_log WHERE action = 'REFUND_APPROVED' ORDER BY id DESC LIMIT 1");
        assertThat(log.get("actor_username")).isEqualTo("admin1");
        assertThat(log.get("outcome")).isEqualTo("SUCCESS");
        assertThat(json.readTree(log.get("details").toString()).get("requestedBy").asText()).isEqualTo("rita");
    }

    @Test
    @Evidence(input = "6. Admin rejects, then the receptionist asks again", expected = "REJECTED, payment unchanged, logged with both usernames; the new request is accepted")
    void aRejectedRequestLeavesThePaymentAlone() throws Exception {
        long id = requested(rita);
        assertThat(body(decide(admin, id, "reject")).get("status").asText()).isEqualTo("REJECTED");
        assertPaymentUnchanged();
        assertThat(lastAudit().get("action")).isEqualTo("REFUND_REJECTED");
        assertThat(lastAudit().get("actor_username")).isEqualTo("admin1");
        assertThat(lastAudit().get("details").toString()).contains("rita");
        assertThat(status(request(rita))).isEqualTo(201);
    }

    @Test
    @Evidence(input = "7. Approve twice; also approve after a rejection and reject after an approval", expected = "Every second decision is 409 and logged; the first one stands")
    void aRequestIsDecidedOnce() throws Exception {
        long rejected = requested(rita);
        decide(admin, rejected, "reject");
        assertThat(status(decide(admin, rejected, "approve"))).isEqualTo(409);
        assertThat(requestStatus(rejected)).isEqualTo("REJECTED");
        assertPaymentUnchanged();

        long approved = requested(rita);
        long before = auditCount("REFUND_APPROVED");
        assertThat(status(decide(admin, approved, "approve"))).isEqualTo(200);
        for (String decision : List.of("approve", "reject")) {
            assertThat(status(decide(admin, approved, decision))).isEqualTo(409);
            assertBlockedIsLogged("admin1", "ALREADY_DECIDED");
        }
        assertThat(requestStatus(approved)).isEqualTo("APPROVED");
        assertThat(auditCount("REFUND_APPROVED") - before).isEqualTo(1);
    }

    // ---- the other rules --------------------------------------------------------------------------------------

    @Test
    @Evidence(input = "A missing, blank and 256-character reason", expected = "400 each and no request")
    void aReasonIsRequired() throws Exception {
        for (String body : List.of("{}", "{\"reason\":\"  \"}", "{\"reason\":\"" + "x".repeat(256) + "\"}")) {
            assertThat(status(post(rita, "/api/payments/" + paymentId + "/refund-requests", body))).isEqualTo(400);
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM refund_requests", Long.class)).isZero();
    }

    @Test
    @Evidence(input = "Receptionist sends REFUND to the old reverse endpoint", expected = "403, payment unchanged, logged")
    void theOldDirectRefundIsClosed() throws Exception {
        assertThat(status(post(rita, "/api/payments/" + paymentId + "/reverse", "{\"type\":\"REFUND\",\"reason\":\"x\"}"))).isEqualTo(403);
        assertBlockedIsLogged("rita", "DIRECT_REFUND");
        assertPaymentUnchanged();
    }

    @Test
    @Evidence(input = "Receptionist voids a payment whose refund is waiting for a decision", expected = "409, payment unchanged, logged")
    void aPaymentCannotBeVoidedWhileARefundIsPending() throws Exception {
        requested(rita);
        assertThat(status(post(rita, "/api/payments/" + paymentId + "/reverse", "{\"type\":\"VOID\",\"reason\":\"x\"}"))).isEqualTo(409);
        assertBlockedIsLogged("rita", "REFUND_PENDING");
        assertPaymentUnchanged();
    }

    @Test
    @Evidence(input = "A refund request for a voided payment", expected = "409, logged")
    void onlyAPaidPaymentCanBeRefunded() throws Exception {
        post(rita, "/api/payments/" + paymentId + "/reverse", "{\"type\":\"VOID\",\"reason\":\"x\"}");
        assertThat(status(request(rita))).isEqualTo(409);
        assertBlockedIsLogged("rita", "NOT_PAID");
    }

    @Test
    @Evidence(input = "Two receptionists request a refund of the same payment at the same moment, ten times", expected = "201 and 409 every time; one pending request; the refused one logged")
    void simultaneousRequestsGiveOne() throws Exception {
        for (int i = 0; i < 10; i++) {
            long blocked = auditCount("REFUND_BLOCKED");
            assertThat(together(List.of(() -> status(request(rita)), () -> status(request(reception2))))).containsExactly(201, 409);
            assertThat(auditCount("REFUND_BLOCKED") - blocked).isEqualTo(1);
            long id = jdbc.queryForObject("SELECT id FROM refund_requests WHERE status = 'PENDING'", Long.class);
            decide(admin, id, "reject");
        }
    }

    @Test
    @Evidence(input = "Two admins approve and reject the same request at the same moment, ten times", expected = "200 and 409 every time; payment state matches the decision that won")
    void simultaneousDecisionsGiveOne() throws Exception {
        User admin2 = newUser("admin2", Role.ADMIN, null);
        for (int i = 0; i < 10; i++) {
            long id = requested(rita);
            assertThat(together(List.of(() -> status(decide(admin, id, "approve")), () -> status(decide(admin2, id, "reject"))))).containsExactly(200, 409);
            String payment = jdbc.queryForObject("SELECT status FROM payments WHERE id = ?", String.class, paymentId);
            if (requestStatus(id).equals("REJECTED")) {
                assertThat(payment).isEqualTo("PAID");
            } else {
                assertThat(payment).isEqualTo("REFUNDED");
                paymentId = body(post(rita, "/api/appointments/" + apptA1.getId() + "/payment",
                        "{\"amount\":500,\"method\":\"CASH\",\"receivedBy\":\"Rita\"}")).get("id").asLong();
            }
        }
    }

    @Test
    @Evidence(input = "SQL as the application's own database account: a second pending request, a decision by the requester, a deletion", expected = "The database refuses all three")
    void theDatabaseBacksTheRules() throws Exception {
        long id = requested(rita);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO refund_requests (payment_id, reason, status, requested_by, requested_at) VALUES (?, 'x', 'PENDING', ?, NOW(3))",
                paymentId, reception2.getId())).isInstanceOf(DataAccessException.class).hasMessageContaining("uq_refund_requests_active");
        assertThatThrownBy(() -> jdbc.update("UPDATE refund_requests SET status = 'APPROVED', decided_by = requested_by, decided_at = NOW(3) WHERE id = ?", id))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("chk_refund_requests_second_person");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM refund_requests WHERE id = ?", id)).isInstanceOf(DataAccessException.class).hasStackTraceContaining("DELETE command denied");
    }

    @Test
    @Evidence(input = "Admin opens the refund list", expected = "Amount, people and reason, but no patient name; opening it is logged; canDecide is false for the person who recorded the payment")
    void theAdminListHoldsNoPatientData() throws Exception {
        requested(reception2);
        ResultActions result = get(admin, "/api/admin/refund-requests");
        assertThat(result.andReturn().getResponse().getContentAsString()).doesNotContain("Pia Garcia", "checkup", "cough");
        JsonNode row = body(result).get(0);
        assertThat(row.get("recordedBy").asText()).isEqualTo(rita.getFullName());
        assertThat(row.get("requestedBy").asText()).isEqualTo(reception2.getFullName());
        assertThat(row.get("canDecide").asBoolean()).isTrue();
        assertThat(lastAudit().get("action")).isEqualTo("REFUND_REQUEST_LIST_VIEWED");
        assertThat(body(get(promoted(rita), "/api/admin/refund-requests")).get(0).get("canDecide").asBoolean()).isFalse();
    }
}
