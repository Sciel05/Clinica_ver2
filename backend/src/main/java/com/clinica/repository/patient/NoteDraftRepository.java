package com.clinica.repository.patient;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Unsent notes, one per account and patient. Plain SQL, so that saving is a single insert-or-update. */
@Repository
public class NoteDraftRepository {

    public record Draft(String text, Instant savedAt) {}

    private final JdbcTemplate jdbc;

    public NoteDraftRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Draft> find(Long userId, Long patientId) {
        return jdbc.query("SELECT text, saved_at FROM note_drafts WHERE user_id = ? AND patient_id = ?",
                (row, n) -> new Draft(row.getString(1), row.getObject(2, LocalDateTime.class).toInstant(ZoneOffset.UTC)),
                userId, patientId).stream().findFirst();
    }

    public void save(Long userId, Long patientId, String text, Instant at) {
        jdbc.update("INSERT INTO note_drafts (user_id, patient_id, text, saved_at) VALUES (?, ?, ?, ?) AS typed "
                + "ON DUPLICATE KEY UPDATE text = typed.text, saved_at = typed.saved_at", userId, patientId, text, utc(at));
    }

    public boolean delete(Long userId, Long patientId) {
        return jdbc.update("DELETE FROM note_drafts WHERE user_id = ? AND patient_id = ?", userId, patientId) > 0;
    }

    /** Returns how many were deleted. */
    public int deleteSavedUntil(Instant limit) {
        return jdbc.update("DELETE FROM note_drafts WHERE saved_at <= ?", utc(limit));
    }

    private static LocalDateTime utc(Instant at) {
        return LocalDateTime.ofInstant(at, ZoneOffset.UTC);
    }
}
