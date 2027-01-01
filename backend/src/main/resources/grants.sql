-- Runtime privileges for the application account (docs/SECURITY_SPEC.md 7.5, control 4).
-- Runs after schema.sql, as the schema owner (clinica_owner, which holds GRANT OPTION on this database), every
-- time the update-database command runs. MySQL cannot grant on a table that does not exist yet, so this cannot live in the Docker
-- init script. The database name is looked up so the same file serves clinica and clinica_test.
--
-- clinica_app may read and write the application tables, but on the audit trail it may only append:
--   audit_log         SELECT, INSERT                (no UPDATE, no DELETE)
--   audit_chain_head  SELECT, UPDATE                (the chain's last hash moves forward)
-- Clinic records are permanent, so it cannot delete them either, and medical history can only be added to:
--   patients, appointments, payments, reversal_requests, disposal_requests, legal_holds   SELECT, INSERT, UPDATE
--   patient_medical_history            SELECT, INSERT
-- Unsent notes (note_drafts) are not records yet, and it must be able to delete them.
-- An old record is erased only through the procedure erase_patient (routines.sql), which it may call.
-- A new table needs a block here, or the application cannot touch it.

SET @sql = CONCAT('GRANT SELECT ON `', DATABASE(), '`.`schema_version` TO ''clinica_app''@''%''');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = CONCAT('GRANT SELECT, INSERT, UPDATE, DELETE ON `', DATABASE(), '`.`doctors` TO ''clinica_app''@''%''');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = CONCAT('GRANT SELECT, INSERT, UPDATE, DELETE ON `', DATABASE(), '`.`doctor_schedules` TO ''clinica_app''@''%''');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = CONCAT('GRANT SELECT, INSERT, UPDATE ON `', DATABASE(), '`.`patients` TO ''clinica_app''@''%''');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = CONCAT('GRANT SELECT, INSERT ON `', DATABASE(), '`.`patient_medical_history` TO ''clinica_app''@''%''');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = CONCAT('GRANT SELECT, INSERT, UPDATE ON `', DATABASE(), '`.`appointments` TO ''clinica_app''@''%''');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = CONCAT('GRANT SELECT, INSERT, UPDATE ON `', DATABASE(), '`.`payments` TO ''clinica_app''@''%''');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = CONCAT('GRANT SELECT, INSERT, UPDATE ON `', DATABASE(), '`.`reversal_requests` TO ''clinica_app''@''%''');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = CONCAT('GRANT SELECT, INSERT, UPDATE, DELETE ON `', DATABASE(), '`.`users` TO ''clinica_app''@''%''');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = CONCAT('GRANT SELECT, INSERT ON `', DATABASE(), '`.`audit_log` TO ''clinica_app''@''%''');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = CONCAT('GRANT SELECT, UPDATE ON `', DATABASE(), '`.`audit_chain_head` TO ''clinica_app''@''%''');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = CONCAT('GRANT SELECT, INSERT, UPDATE, DELETE ON `', DATABASE(), '`.`note_drafts` TO ''clinica_app''@''%''');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = CONCAT('GRANT SELECT, INSERT, UPDATE ON `', DATABASE(), '`.`disposal_requests` TO ''clinica_app''@''%''');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = CONCAT('GRANT SELECT, INSERT, UPDATE ON `', DATABASE(), '`.`legal_holds` TO ''clinica_app''@''%''');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = CONCAT('GRANT SELECT ON `', DATABASE(), '`.`last_consultations` TO ''clinica_app''@''%''');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = CONCAT('GRANT EXECUTE ON PROCEDURE `', DATABASE(), '`.`erase_patient` TO ''clinica_app''@''%''');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- Databases set up before records became permanent still hold the wider privileges: take them back.

SET @sql = CONCAT('REVOKE IF EXISTS DELETE ON `', DATABASE(), '`.`patients` FROM ''clinica_app''@''%''');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = CONCAT('REVOKE IF EXISTS UPDATE, DELETE ON `', DATABASE(), '`.`patient_medical_history` FROM ''clinica_app''@''%''');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = CONCAT('REVOKE IF EXISTS DELETE ON `', DATABASE(), '`.`appointments` FROM ''clinica_app''@''%''');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = CONCAT('REVOKE IF EXISTS DELETE ON `', DATABASE(), '`.`payments` FROM ''clinica_app''@''%''');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
