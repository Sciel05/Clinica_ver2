-- Run after schema.sql by the update-database command, as the schema owner. Statements here end with $$.
--
-- Erases one patient record (docs/DECISIONS.md F12). It runs with the owner's rights, so that the application account can
-- have a record erased in this one way without any right to delete records. It checks every rule again by itself.
-- The visit and payment rows stay, without the patient's details.
DROP PROCEDURE IF EXISTS erase_patient $$

CREATE PROCEDURE erase_patient(IN p_request BIGINT)
SQL SECURITY DEFINER
BEGIN
    DECLARE v_patient BIGINT;
    SELECT r.patient_id INTO v_patient
    FROM disposal_requests r JOIN patients p ON p.id = r.patient_id
    WHERE r.id = p_request AND r.status = 'APPROVED' AND r.decided_by <> r.requested_by AND p.erased_at IS NULL
    FOR UPDATE;
    IF v_patient IS NULL THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'No approved request for a record that still exists';
    END IF;
    IF EXISTS (SELECT 1 FROM legal_holds WHERE patient_id = v_patient AND released_at IS NULL) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'The record is under legal hold';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM last_consultations WHERE patient_id = v_patient
                   AND last_on < DATE(UTC_TIMESTAMP() + INTERVAL 8 HOUR) - INTERVAL 7 YEAR) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'The last consultation is not more than 7 years ago';
    END IF;

    DELETE FROM note_drafts WHERE patient_id = v_patient;
    DELETE FROM patient_medical_history WHERE patient_id = v_patient;
    UPDATE appointments SET ailment = NULL, cancel_reason = IF(cancel_reason IS NULL, NULL, 'Erased') WHERE patient_id = v_patient;
    UPDATE legal_holds SET reason = 'Erased', release_reason = 'Erased' WHERE patient_id = v_patient;
    UPDATE patients SET name = 'Erased record', age = 0, contact = CONCAT('erased-', id), ailment = 'Erased',
        insurance_provider = NULL, archived = TRUE, erased_at = UTC_TIMESTAMP(3) WHERE id = v_patient;
END $$
