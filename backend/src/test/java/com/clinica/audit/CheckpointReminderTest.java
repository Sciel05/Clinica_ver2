package com.clinica.audit;

import static org.assertj.core.api.Assertions.assertThat;

import com.clinica.support.Evidence;
import com.clinica.support.IntegrationTestBase;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** docs/DECISIONS.md F11: the admin is reminded to save an audit checkpoint every 7 days, until it is done. */
class CheckpointReminderTest extends IntegrationTestBase {

    private JsonNode reminder() throws Exception {
        var result = get(admin, "/api/admin/audit-logs/checkpoint-status");
        assertThat(status(result)).isEqualTo(200);
        return body(result);
    }

    private void saveCheckpoint() throws Exception {
        assertThat(status(post(admin, "/api/admin/audit-logs/checkpoint", null))).isEqualTo(200);
    }

    @Test
    @Evidence(input = "A checkpoint is saved; the clock moves to just before 7 days, to 7 days, then 30 more", expected = "Not due, due, still due; the date of the last one is shown throughout")
    void theReminderComesAfterSevenDaysAndStays() throws Exception {
        saveCheckpoint();
        Instant saved = clock.instant();
        assertThat(reminder().get("due").asBoolean()).isFalse();
        clock.advance(Duration.ofDays(7).minusSeconds(1));
        assertThat(reminder().get("due").asBoolean()).isFalse();
        clock.advance(Duration.ofSeconds(1));
        assertThat(reminder().get("due").asBoolean()).isTrue();
        clock.advance(Duration.ofDays(30));
        assertThat(reminder().get("due").asBoolean()).isTrue();
        assertThat(Duration.between(Instant.parse(reminder().get("lastSavedAt").asText()), saved).abs()).isLessThan(Duration.ofSeconds(5));
    }

    @Test
    @Evidence(input = "The reminder is due; the admin verifies the log and views it, then saves a checkpoint", expected = "Looking does not clear it, saving does")
    void onlySavingACheckpointClearsIt() throws Exception {
        saveCheckpoint();
        clock.advance(Duration.ofDays(8));
        get(admin, "/api/admin/audit-logs/verify");
        get(admin, "/api/admin/audit-logs");
        assertThat(reminder().get("due").asBoolean()).isTrue();
        saveCheckpoint();
        assertThat(reminder().get("due").asBoolean()).isFalse();
    }

    @Test
    @Evidence(input = "A receptionist and a doctor ask for the reminder", expected = "403")
    void onlyTheAdminSeesIt() throws Exception {
        assertThat(status(get(rita, "/api/admin/audit-logs/checkpoint-status"))).isEqualTo(403);
        assertThat(status(get(docA, "/api/admin/audit-logs/checkpoint-status"))).isEqualTo(403);
    }
}
