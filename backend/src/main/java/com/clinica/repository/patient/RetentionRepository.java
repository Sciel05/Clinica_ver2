package com.clinica.repository.patient;

import com.clinica.dto.patient.RetentionResponse.Disposal;
import com.clinica.dto.patient.RetentionResponse.DueRecord;
import com.clinica.dto.patient.RetentionResponse.Hold;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Retention lists, holds and disposal requests. Plain SQL: the last consultation is a database view. */
@Repository
public class RetentionRepository {

    public record Request(Long patientId, String status, Long requestedBy) {}

    public record HeldRecord(Long patientId, boolean released) {}

    private static final String NOT_HELD = "NOT EXISTS (SELECT 1 FROM legal_holds h WHERE h.patient_id = p.id AND h.released_at IS NULL)";

    private final JdbcTemplate jdbc;

    public RetentionRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ---- lists ------------------------------------------------------------------------------------------------

    /** Records whose last consultation was before this day and that are not on hold, oldest first. */
    public List<DueRecord> findDue(LocalDate before) {
        return jdbc.query("SELECT p.id, p.name, c.last_on FROM patients p JOIN last_consultations c ON c.patient_id = p.id "
                        + "WHERE p.erased_at IS NULL AND c.last_on < ? AND " + NOT_HELD + " ORDER BY c.last_on, p.id",
                (row, n) -> new DueRecord(row.getLong(1), row.getString(2), row.getObject(3, LocalDate.class)), before);
    }

    public List<Hold> findActiveHolds() {
        return jdbc.query("SELECT h.id, h.patient_id, p.name, h.reason, u.full_name, h.placed_at FROM legal_holds h "
                        + "JOIN patients p ON p.id = h.patient_id LEFT JOIN users u ON u.id = h.placed_by "
                        + "WHERE h.released_at IS NULL ORDER BY h.id",
                (row, n) -> new Hold(row.getLong(1), row.getLong(2), row.getString(3), row.getString(4), row.getString(5), utc(row, 6)));
    }

    /** Newest first. canDecide: pending, and not requested by this user. */
    public List<Disposal> findRequests(Long callerId, boolean admin) {
        return jdbc.query("SELECT r.id, r.patient_id, p.name, r.last_consultation, r.reason, r.status, a.full_name, r.requested_at, "
                        + "b.full_name, r.decided_at, r.requested_by FROM disposal_requests r JOIN patients p ON p.id = r.patient_id "
                        + "LEFT JOIN users a ON a.id = r.requested_by LEFT JOIN users b ON b.id = r.decided_by ORDER BY r.id DESC",
                (row, n) -> new Disposal(row.getLong(1), row.getLong(2), row.getString(3), row.getObject(4, LocalDate.class),
                        row.getString(5), row.getString(6), row.getString(7), utc(row, 8), row.getString(9), utc(row, 10),
                        admin && "PENDING".equals(row.getString(6)) && row.getLong(11) != callerId));
    }

    // ---- one record -------------------------------------------------------------------------------------------

    /** Locks the patient row: every change for one record runs after the other. Empty if unknown or already erased. */
    public boolean lockPatient(Long patientId) {
        return !jdbc.queryForList("SELECT id FROM patients WHERE id = ? AND erased_at IS NULL FOR UPDATE", Long.class, patientId).isEmpty();
    }

    public Optional<LocalDate> lastConsultation(Long patientId) {
        return jdbc.queryForList("SELECT last_on FROM last_consultations WHERE patient_id = ?", LocalDate.class, patientId)
                .stream().findFirst();
    }

    public boolean isHeld(Long patientId) {
        return !jdbc.queryForList("SELECT id FROM legal_holds WHERE patient_id = ? AND released_at IS NULL", Long.class, patientId).isEmpty();
    }

    public boolean hasPendingRequest(Long patientId) {
        return !jdbc.queryForList("SELECT id FROM disposal_requests WHERE patient_id = ? AND status = 'PENDING'", Long.class, patientId).isEmpty();
    }

    public Optional<Request> findRequest(Long id) {
        return jdbc.query("SELECT patient_id, status, requested_by FROM disposal_requests WHERE id = ?",
                (row, n) -> new Request(row.getLong(1), row.getString(2), row.getLong(3)), id).stream().findFirst();
    }

    public String requesterOf(Long requestId) {
        return jdbc.queryForObject("SELECT COALESCE(u.username, 'unknown') FROM disposal_requests r LEFT JOIN users u ON u.id = r.requested_by "
                + "WHERE r.id = ?", String.class, requestId);
    }

    public Optional<HeldRecord> findHold(Long id) {
        return jdbc.query("SELECT patient_id, released_at IS NOT NULL FROM legal_holds WHERE id = ?",
                (row, n) -> new HeldRecord(row.getLong(1), row.getBoolean(2)), id).stream().findFirst();
    }

    // ---- changes ----------------------------------------------------------------------------------------------

    public void addRequest(Long patientId, LocalDate lastConsultation, String reason, Long by, Instant at) {
        jdbc.update("INSERT INTO disposal_requests (patient_id, last_consultation, reason, requested_by, requested_at) VALUES (?, ?, ?, ?, ?)",
                patientId, lastConsultation, reason, by, utc(at));
    }

    public void decide(Long requestId, String status, Long by, Instant at) {
        jdbc.update("UPDATE disposal_requests SET status = ?, decided_by = ?, decided_at = ? WHERE id = ?", status, by, utc(at), requestId);
    }

    /** Cannot be undone. The procedure (routines.sql) checks the rules again. */
    public void erase(Long approvedRequestId) {
        jdbc.update("CALL erase_patient(?)", approvedRequestId);
    }

    public void addHold(Long patientId, String reason, Long by, Instant at) {
        jdbc.update("INSERT INTO legal_holds (patient_id, reason, placed_by, placed_at) VALUES (?, ?, ?, ?)", patientId, reason, by, utc(at));
    }

    public void releaseHold(Long holdId, String reason, Long by, Instant at) {
        jdbc.update("UPDATE legal_holds SET released_by = ?, released_at = ?, release_reason = ? WHERE id = ?", by, utc(at), reason, holdId);
    }

    private static LocalDateTime utc(Instant at) {
        return LocalDateTime.ofInstant(at, ZoneOffset.UTC);
    }

    private static Instant utc(ResultSet row, int column) throws SQLException {
        LocalDateTime at = row.getObject(column, LocalDateTime.class);
        return at == null ? null : at.toInstant(ZoneOffset.UTC);
    }
}
