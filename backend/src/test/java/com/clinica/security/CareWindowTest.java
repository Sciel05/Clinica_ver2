package com.clinica.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.clinica.model.appointment.AppointmentStatus;
import com.clinica.support.Evidence;
import com.clinica.support.IntegrationTestBase;
import java.time.Duration;
import java.time.LocalTime;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.JsonNode;

/** docs/DECISIONS.md F4: a doctor reaches a record from 7 days before a visit until 90 days after it, and only then. */
class CareWindowTest extends IntegrationTestBase {

    private int open() throws Exception {
        return status(get(docA, "/api/patients/" + patient1.getId()));
    }

    private void moveVisit(int daysFromToday, AppointmentStatus status) {
        jdbc.update("UPDATE appointments SET appointment_date = ?, status = ? WHERE id = ?",
                clinicToday().plusDays(daysFromToday), status.name(), apptA1.getId());
    }

    @Test
    @Evidence(input = "Visits 91 and 90 days ago, and 7 and 8 days ahead; SCHEDULED, COMPLETED and PAID",
            expected = "403, 200, 200, 403 for every status")
    void accessOpensAndClosesExactlyAtTheWindowEdges() throws Exception {
        for (AppointmentStatus status : new AppointmentStatus[]{AppointmentStatus.SCHEDULED, AppointmentStatus.COMPLETED, AppointmentStatus.PAID}) {
            for (var edge : Map.of(-91, 403, -90, 200, 7, 200, 8, 403).entrySet()) {
                moveVisit(edge.getKey(), status);
                assertThat(open()).as(status + " at " + edge.getKey() + " days").isEqualTo(edge.getValue());
                assertThat(body(get(docA, "/api/patients"))).as("list, " + status + " at " + edge.getKey()).hasSize(edge.getValue() == 200 ? 1 : 0);
            }
        }
    }

    @Test
    @Evidence(input = "Yesterday's visit; the clock moves 89 days, then 1 more", expected = "200, then 403 for reading and for both kinds of writing")
    void accessEndsByItselfAsTimePasses() throws Exception {
        clock.advance(Duration.ofDays(89));
        assertThat(open()).isEqualTo(200);
        clock.advance(Duration.ofDays(1));
        assertThat(open()).isEqualTo(403);
        String path = "/api/patients/" + patient1.getId();
        assertThat(status(post(docA, path + "/history", "{\"entry\":\"late\"}"))).isEqualTo(403);
        assertThat(status(call(docA, HttpMethod.PUT, path + "/medical-background", "{\"background\":\"late\"}"))).isEqualTo(403);
    }

    @Test
    @Evidence(input = "The only visit inside the window is cancelled", expected = "200 before, 403 after, and the patient leaves the doctor's list")
    void aCancelledVisitGrantsNothing() throws Exception {
        assertThat(open()).isEqualTo(200);
        call(rita, HttpMethod.PATCH, "/api/appointments/" + apptA1.getId() + "/cancel", "{\"reason\":\"no show\"}");
        assertThat(open()).isEqualTo(403);
        assertThat(body(get(docA, "/api/patients"))).isEmpty();
    }

    @Test
    @Evidence(input = "Doctor opens a record, lists patients, writes a note and a background; two visits are in the window",
            expected = "Each audit row names the latest visit that justifies the access")
    void everyClinicalAuditRowNamesTheVisitThatJustifiesIt() throws Exception {
        long latest = newAppointment(patient1, doctorA, LocalTime.of(15, 0)).getId();
        String path = "/api/patients/" + patient1.getId();
        get(docA, path);
        post(docA, path + "/history", "{\"entry\":\"note\"}");
        call(docA, HttpMethod.PUT, path + "/medical-background", "{\"background\":\"asthma\"}");
        for (String action : new String[]{"PATIENT_RECORD_VIEWED", "MEDICAL_HISTORY_APPENDED", "MEDICAL_BACKGROUND_SET"}) {
            assertThat(details(action).get("appointmentId").asLong()).as(action).isEqualTo(latest);
        }
        get(docA, "/api/patients");
        assertThat(details("PATIENT_LIST_VIEWED").get("appointmentIds").toString()).isEqualTo("[" + latest + "]");
    }

    @Test
    @Evidence(input = "Doctor lists appointments with their visit inside, then outside, the window",
            expected = "Visit reason shown, then left out; the receptionist still sees it")
    void theVisitReasonIsHiddenFromTheDoctorOutsideTheWindow() throws Exception {
        assertThat(body(get(docA, "/api/appointments")).get(0).get("ailment").asText()).isEqualTo("checkup");
        moveVisit(-91, AppointmentStatus.COMPLETED);
        assertThat(body(get(docA, "/api/appointments")).get(0).get("ailment").isNull()).isTrue();
        assertThat(get(rita, "/api/appointments").andReturn().getResponse().getContentAsString()).contains("checkup");
    }

    private JsonNode details(String action) {
        return json.readTree(jdbc.queryForObject(
                "SELECT details FROM audit_log WHERE action = ? ORDER BY id DESC LIMIT 1", String.class, action));
    }
}
