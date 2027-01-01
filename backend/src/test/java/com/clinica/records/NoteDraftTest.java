package com.clinica.records;

import static org.assertj.core.api.Assertions.assertThat;

import com.clinica.model.patient.Patient;
import com.clinica.model.user.User;
import com.clinica.service.patient.NoteDraftService;
import com.clinica.support.Evidence;
import com.clinica.support.IntegrationTestBase;
import java.time.Duration;
import java.time.LocalTime;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.test.web.servlet.ResultActions;

/** docs/DECISIONS.md F10: a note being typed is kept on the server for its author, for 72 hours at most. */
class NoteDraftTest extends IntegrationTestBase {

    private String path(Patient patient) {
        return "/api/patients/" + patient.getId() + "/note-draft";
    }

    private ResultActions save(User as, Patient patient, String text) throws Exception {
        return call(as, HttpMethod.PUT, path(patient), "{\"text\":\"" + text + "\"}");
    }

    private String draft(User as, Patient patient) throws Exception {
        ResultActions result = get(as, path(patient));
        assertThat(status(result)).isEqualTo(200);
        return body(result).get("text").asText();
    }

    private int storedDrafts() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM note_drafts", Integer.class);
    }

    @Test
    @Evidence(input = "A doctor types half a note, types more, then opens the patient again", expected = "The latest text comes back, and it is not part of the record")
    void aHalfTypedNoteComesBack() throws Exception {
        assertThat(draft(docA, patient1)).isEmpty();
        assertThat(status(save(docA, patient1, "fever since"))).isEqualTo(200);
        assertThat(status(save(docA, patient1, "fever since Monday"))).isEqualTo(200);
        assertThat(draft(docA, patient1)).isEqualTo("fever since Monday");
        assertThat(storedDrafts()).isEqualTo(1);
        assertThat(body(get(docA, "/api/patients/" + patient1.getId())).get("medicalHistory")).isEmpty();
    }

    @Test
    @Evidence(input = "Another doctor of the same patient, an unlinked doctor, a receptionist and an admin ask for the draft",
            expected = "The other doctor gets an empty one; the rest get 403")
    void onlyItsAuthorSeesADraft() throws Exception {
        newAppointment(patient1, doctorB, LocalTime.of(11, 0)); // doctor B may now open the same record
        save(docA, patient1, "private thought");
        assertThat(draft(docB, patient1)).isEmpty();
        assertThat(status(get(docA, path(patient2)))).isEqualTo(403);
        assertThat(status(save(docA, patient2, "x"))).isEqualTo(403);
        assertThat(status(get(rita, path(patient1)))).isEqualTo(403);
        assertThat(status(get(admin, path(patient1)))).isEqualTo(403);
    }

    @Test
    @Evidence(input = "The note is added to the record", expected = "The draft is gone; the other doctor's own draft stays")
    void addingTheNoteDeletesTheDraft() throws Exception {
        newAppointment(patient1, doctorB, LocalTime.of(11, 0));
        save(docA, patient1, "fever");
        save(docB, patient1, "rash");
        assertThat(status(post(docA, "/api/patients/" + patient1.getId() + "/history", "{\"entry\":\"fever\"}"))).isEqualTo(201);
        assertThat(draft(docA, patient1)).isEmpty();
        assertThat(draft(docB, patient1)).isEqualTo("rash");
    }

    @Test
    @Evidence(input = "The doctor clears the text box", expected = "Nothing is stored any more")
    void clearingTheTextDeletesTheDraft() throws Exception {
        save(docA, patient1, "fever");
        assertThat(status(save(docA, patient1, "  "))).isEqualTo(200);
        assertThat(storedDrafts()).isZero();
    }

    @Test
    @Evidence(input = "A draft read just before and exactly 72 hours after it was last saved", expected = "Still there, then gone")
    void aDraftEndsAfter72Hours() throws Exception {
        save(docA, patient1, "fever");
        clock.advance(Duration.ofHours(72).minusSeconds(1));
        assertThat(draft(docA, patient1)).isEqualTo("fever");
        clock.advance(Duration.ofSeconds(1));
        assertThat(draft(docA, patient1)).isEmpty();
    }

    @Test
    @Evidence(input = "The hourly job with one draft saved 72 hours ago and one just now", expected = "Only the old one is deleted from the database, and that is logged with the count")
    void theHourlyJobDeletesExpiredDrafts() throws Exception {
        save(docA, patient1, "old");
        clock.advance(Duration.ofHours(72));
        newAppointment(patient1, doctorB, LocalTime.of(11, 0));
        save(docB, patient1, "new");
        NoteDraftService service = context.getBean(NoteDraftService.class);
        service.deleteExpired();
        service.deleteExpired(); // nothing left, so nothing more is logged
        assertThat(jdbc.queryForList("SELECT text FROM note_drafts", String.class)).containsExactly("new");
        assertThat(jdbc.queryForObject("SELECT details FROM audit_log WHERE action = 'NOTE_DRAFTS_EXPIRED' ORDER BY id DESC LIMIT 1", String.class))
                .contains("1");
    }

    @Test
    @Evidence(input = "The visit that gave access is cancelled while a draft exists", expected = "403: a draft does not extend access")
    void aDraftDoesNotKeepAccessOpen() throws Exception {
        save(docA, patient1, "fever");
        call(rita, HttpMethod.PATCH, "/api/appointments/" + apptA1.getId() + "/cancel", "{\"reason\":\"no show\"}");
        assertThat(status(get(docA, path(patient1)))).isEqualTo(403);
        assertThat(status(save(docA, patient1, "more"))).isEqualTo(403);
    }

    @Test
    @Evidence(input = "A draft of 2000 and of 2001 characters", expected = "Saved, then 400 (the same limit as a note)")
    void aDraftHasTheSameLimitAsANote() throws Exception {
        assertThat(status(save(docA, patient1, "a".repeat(2000)))).isEqualTo(200);
        assertThat(status(save(docA, patient1, "a".repeat(2001)))).isEqualTo(400);
    }

    @Test
    @Evidence(input = "A draft is started, saved again, opened and cleared", expected = "Started, opened and deleted are logged once each, without the text")
    void draftsAreLoggedWithoutTheirText() throws Exception {
        long before = lastAuditId();
        save(docA, patient1, "zebra-symptom");
        save(docA, patient1, "zebra-symptom two");
        draft(docA, patient1);
        save(docA, patient1, "");
        assertThat(jdbc.queryForList("SELECT action FROM audit_log WHERE id > ? ORDER BY id", String.class, before))
                .containsExactly("NOTE_DRAFT_STARTED", "NOTE_DRAFT_OPENED", "NOTE_DRAFT_DELETED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE details LIKE '%zebra%'", Integer.class)).isZero();
    }
}
