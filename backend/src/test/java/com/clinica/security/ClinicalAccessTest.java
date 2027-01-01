package com.clinica.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.clinica.model.appointment.AppointmentStatus;
import com.clinica.model.patient.MedicalHistoryEntry;
import com.clinica.model.user.Role;
import com.clinica.model.user.User;
import com.clinica.support.Evidence;
import com.clinica.support.IntegrationTestBase;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.JsonNode;

/** docs/SECURITY_SPEC.md 12, tests 2 and 3: field filtering and the doctor-patient link. */
class ClinicalAccessTest extends IntegrationTestBase {

    private static final String NOTE = "sensitive-note-xyz-0042";

    // ---- field filtering ----------------------------------------------------------------------------------

    @Test
    @Evidence(input = "Receptionist reads patient lists, a patient with history, and appointments",
            expected = "No response contains medicalHistory or its text")
    void frontDeskNeverReceivesMedicalHistory() throws Exception {
        patient1.addHistoryEntry(new MedicalHistoryEntry("Medical Background: hypertension", null, null, null, null));
        patient1.addHistoryEntry(new MedicalHistoryEntry(NOTE, null, null, null, null));
        patients.save(patient1);

        for (String path : new String[]{"/api/patients", "/api/patients/" + patient1.getId(), "/api/patients?archived=true"}) {
            String body = get(rita, path).andReturn().getResponse().getContentAsString();
            assertThat(body).as(path).doesNotContain("medicalHistory").doesNotContain(NOTE).doesNotContain("hypertension");
        }
        String appointmentsBody = get(rita, "/api/appointments").andReturn().getResponse().getContentAsString();
        assertThat(appointmentsBody).doesNotContain("medicalHistory").doesNotContain(NOTE);
    }

    @Test
    @Evidence(input = "Doctor created with a salary field; receptionist and doctor read doctors, appointments and patients",
            expected = "No response contains salary and the doctors table has no salary column")
    void noResponseAnywhereContainsSalary() throws Exception {
        String request = "{\"name\":\"Dr. New\",\"age\":40,\"contact\":\"0917\",\"salary\":99999,\"schedules\":"
                + "[{\"dayOfWeek\":\"MONDAY\",\"startTime\":\"08:00\",\"endTime\":\"12:00\"}]}";
        assertThat(status(post(rita, "/api/doctors", request))).isEqualTo(201);
        for (String path : new String[]{"/api/doctors", "/api/appointments", "/api/patients"}) {
            for (User caller : new User[]{rita, docA}) {
                assertThat(get(caller, path).andReturn().getResponse().getContentAsString()).as(path).doesNotContainIgnoringCase("salary");
            }
        }
        Integer column = jdbc.queryForObject(
                "SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'doctors' AND COLUMN_NAME = 'salary'",
                Integer.class);
        assertThat(column).as("doctors.salary column").isZero();
    }

    @Test
    @Evidence(input = "Receptionist sends medicalBackground when creating and when updating a patient",
            expected = "400 for both")
    void frontDeskCannotWriteAMedicalBackground() throws Exception {
        String create = "{\"name\":\"Back Ground\",\"age\":5,\"contact\":\"0919\",\"medicalBackground\":\"diabetes\"}";
        assertThat(status(post(rita, "/api/patients", create))).isEqualTo(400);
        String update = "{\"name\":\"Pam Torres\",\"age\":31,\"contact\":\"09180000003\",\"medicalBackground\":\"asthma\"}";
        assertThat(status(call(rita, HttpMethod.PUT, "/api/patients/" + patient3.getId(), update))).isEqualTo(400);
    }

    @Test
    @Evidence(input = "Receptionist books a visit with the reason 'persistent cough'",
            expected = "201, medical history stays empty, and the doctor sees the reason in the appointment list")
    void bookingNeverWritesToTheMedicalHistoryAndDoctorsSeeTheVisitReason() throws Exception {
        String date = LocalDate.now().plusDays(2).toString();
        String booking = "{\"patientId\":%d,\"doctorId\":%d,\"appointmentDate\":\"%s\",\"startTime\":\"10:00\",\"ailment\":\"persistent cough\",\"paymentMethod\":\"CASH\"}"
                .formatted(patient1.getId(), doctorA.getId(), date);
        assertThat(status(post(rita, "/api/appointments", booking))).isEqualTo(201);

        JsonNode record = body(get(docA, "/api/patients/" + patient1.getId()));
        assertThat(record.get("medicalHistory")).as("history after booking").isEmpty();
        JsonNode list = body(get(docA, "/api/appointments"));
        assertThat(list.toString()).contains("persistent cough");
    }

    @Test
    @Evidence(input = "Doctor completes their own appointment",
            expected = "200 and medical history stays empty")
    void completingAnAppointmentNeverWritesToTheMedicalHistoryEither() throws Exception {
        assertThat(status(call(docA, HttpMethod.PATCH, "/api/appointments/" + apptA1.getId() + "/complete", null))).isEqualTo(200);
        assertThat(body(get(docA, "/api/patients/" + patient1.getId())).get("medicalHistory")).isEmpty();
    }

    @Test
    @Evidence(input = "Archive a patient, list, book, then restore",
            expected = "Only in the archived list, booking gets 400, and back in the default list after restore")
    void archivedPatientsLeaveTheDefaultListAndCannotBeBooked() throws Exception {
        assertThat(status(call(rita, HttpMethod.PATCH, "/api/patients/" + patient3.getId() + "/archive", null))).isEqualTo(200);
        assertThat(get(rita, "/api/patients").andReturn().getResponse().getContentAsString()).doesNotContain("Pam Torres");
        assertThat(get(rita, "/api/patients?archived=true").andReturn().getResponse().getContentAsString()).contains("Pam Torres");
        String booking = "{\"patientId\":%d,\"doctorId\":%d,\"appointmentDate\":\"%s\",\"startTime\":\"11:00\",\"paymentMethod\":\"CASH\"}"
                .formatted(patient3.getId(), doctorA.getId(), LocalDate.now().plusDays(2));
        assertThat(status(post(rita, "/api/appointments", booking))).isEqualTo(400);
        assertThat(status(call(rita, HttpMethod.PATCH, "/api/patients/" + patient3.getId() + "/restore", null))).isEqualTo(200);
        assertThat(get(rita, "/api/patients").andReturn().getResponse().getContentAsString()).contains("Pam Torres");
    }

    @Test
    @Evidence(input = "DELETE /api/patients/{id} as receptionist",
            expected = "403 and the patient still exists")
    void thereIsNoWayToDeleteAPatient() throws Exception {
        assertThat(status(call(rita, HttpMethod.DELETE, "/api/patients/" + patient3.getId(), null))).isEqualTo(403);
        assertThat(patients.existsById(patient3.getId())).isTrue();
    }

    // ---- the doctor-patient link ----------------------------------------------------------------------------

    @Test
    @Evidence(input = "Doctor lists patients and opens the linked one",
            expected = "Only the linked patient is listed, with medical history; 200 for the record")
    void doctorReadsALinkedPatientWithHistoryAndOnlyThat() throws Exception {
        JsonNode list = body(get(docA, "/api/patients"));
        assertThat(list).hasSize(1);
        assertThat(list.get(0).get("id").asLong()).isEqualTo(patient1.getId());
        assertThat(list.get(0).has("medicalHistory")).isTrue();
        assertThat(status(get(docA, "/api/patients/" + patient1.getId()))).isEqualTo(200);
    }

    @Test
    @Evidence(input = "Doctor opens two unlinked patients and an id that does not exist",
            expected = "403 for all three")
    void doctorIsDeniedAnUnlinkedOrUnknownPatient() throws Exception {
        assertThat(status(get(docA, "/api/patients/" + patient2.getId()))).isEqualTo(403);
        assertThat(status(get(docA, "/api/patients/" + patient3.getId()))).isEqualTo(403);
        assertThat(status(get(docA, "/api/patients/999999"))).as("unknown id looks the same").isEqualTo(403);
    }

    @Test
    @Evidence(input = "Doctor opens a patient whose only appointment with them is PAID",
            expected = "200")
    void aPaidVisitStillOpensTheRecord() throws Exception {
        apptA1.setStatus(AppointmentStatus.PAID);
        appointments.save(apptA1);
        assertThat(status(get(docA, "/api/patients/" + patient1.getId()))).isEqualTo(200);
    }

    @Test
    @Evidence(input = "Doctor writes history and background for a linked and an unlinked patient, plus a blank and a 2001-character entry",
            expected = "Saved for the linked patient, 403 for the unlinked one, 400 for the invalid entries; receptionist sees none of it")
    void doctorWritesHistoryAndBackgroundOnlyForLinkedPatients() throws Exception {
        String path = "/api/patients/" + patient1.getId();
        JsonNode appended = body(post(docA, path + "/history", "{\"entry\":\"" + NOTE + "\"}"));
        assertThat(appended.get("medicalHistory").toString()).contains(NOTE);
        assertThat(status(post(docA, path + "/history", "{\"entry\":\"   \"}"))).isEqualTo(400);
        assertThat(status(post(docA, path + "/history", "{\"entry\":\"" + "x".repeat(2001) + "\"}"))).isEqualTo(400);
        assertThat(status(post(docA, "/api/patients/" + patient2.getId() + "/history", "{\"entry\":\"nope\"}"))).isEqualTo(403);

        JsonNode background = body(call(docA, HttpMethod.PUT, path + "/medical-background", "{\"background\":\"hypertension\"}"));
        assertThat(background.get("medicalHistory").toString()).contains("hypertension");
        assertThat(status(call(docA, HttpMethod.PUT, "/api/patients/" + patient2.getId() + "/medical-background",
                "{\"background\":\"x\"}"))).isEqualTo(403);
        assertThat(get(rita, path).andReturn().getResponse().getContentAsString())
                .as("the front desk still sees none of it").doesNotContain(NOTE).doesNotContain("hypertension");
    }

    @Test
    @Evidence(input = "Doctor lists appointments, completes another doctor's, then their own twice",
            expected = "Only their own listed; 403, then 200, then 400")
    void doctorSeesAndCompletesOnlyTheirOwnAppointments() throws Exception {
        JsonNode own = body(get(docA, "/api/appointments"));
        assertThat(own).hasSize(1);
        assertThat(own.get(0).get("id").asLong()).isEqualTo(apptA1.getId());
        assertThat(status(call(docA, HttpMethod.PATCH, "/api/appointments/" + apptB2.getId() + "/complete", null))).isEqualTo(403);
        assertThat(status(call(docA, HttpMethod.PATCH, "/api/appointments/" + apptA1.getId() + "/complete", null))).isEqualTo(200);
        assertThat(status(call(docA, HttpMethod.PATCH, "/api/appointments/" + apptA1.getId() + "/complete", null)))
                .as("already completed").isEqualTo(400);
    }

    @Test
    @Evidence(input = "Doctor and receptionist complete a PAID appointment",
            expected = "400 for both")
    void aPaidAppointmentCannotBeCompletedAgain() throws Exception {
        apptA1.setStatus(AppointmentStatus.PAID);
        appointments.save(apptA1);
        for (User caller : new User[]{docA, rita}) {
            assertThat(status(call(caller, HttpMethod.PATCH, "/api/appointments/" + apptA1.getId() + "/complete", null))).isEqualTo(400);
        }
    }

    @Test
    @Evidence(input = "Doctor record deleted directly in the database; the still enabled account reads patients and appointments",
            expected = "403 for every request")
    void aDoctorAccountWithoutAValidLinkIsDeniedEverything() throws Exception {
        // The doctor record is deleted behind the application's back: the foreign key clears the link and leaves the
        // account enabled. (Clearing the link directly is refused by the database, see DoctorAccountRuleTest.)
        ownerJdbc.update("DELETE FROM appointments WHERE doctor_id = ?", doctorA.getId());
        jdbc.update("DELETE FROM doctors WHERE id = ?", doctorA.getId());
        User unlinked = users.findById(docA.getId()).orElseThrow();
        assertThat(unlinked.getDoctorId()).isNull();
        assertThat(unlinked.isEnabled()).isTrue();
        for (String path : new String[]{"/api/patients", "/api/patients/" + patient1.getId(), "/api/appointments"}) {
            assertThat(status(get(docA, path))).as(path).isEqualTo(403);
        }
    }

    @Test
    @Evidence(input = "Disabled doctor account reads patients and appointments",
            expected = "403 for both")
    void aDisabledDoctorAccountIsDeniedEverything() throws Exception {
        docA.setEnabled(false);
        users.save(docA);
        assertThat(status(get(docA, "/api/patients"))).isEqualTo(403);
        assertThat(status(get(docA, "/api/appointments"))).isEqualTo(403);
    }

    @Test
    @Evidence(input = "Receptionist deletes a doctor record that has an account",
            expected = "204, the account is disabled and gets 403")
    void deletingADoctorRecordDisablesTheLinkedAccount() throws Exception {
        var spare = newDoctor("Dr. Spare", "09170000009");
        User spareAccount = newUser("docspare", Role.DOCTOR, spare.getId());
        assertThat(status(call(rita, HttpMethod.DELETE, "/api/doctors/" + spare.getId(), null))).isEqualTo(204);
        assertThat(users.findById(spareAccount.getId()).orElseThrow().isEnabled()).isFalse();
        assertThat(status(get(spareAccount, "/api/patients"))).isEqualTo(403);
    }

    @Test
    @Evidence(input = "Admin reads patients, a patient, doctors, appointments and payments",
            expected = "403 for all five")
    void adminHasNoAccessToClinicalData() throws Exception {
        for (String path : new String[]{"/api/patients", "/api/patients/" + patient1.getId(), "/api/doctors", "/api/appointments", "/api/payments"}) {
            assertThat(status(get(admin, path))).as(path).isEqualTo(403);
        }
    }
}
