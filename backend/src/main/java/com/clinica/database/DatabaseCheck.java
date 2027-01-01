package com.clinica.database;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Stops the application from starting on tables that do not match it, or with the owner password within its reach
 * (docs/DECISIONS.md F9).
 */
@Component
public class DatabaseCheck {

    public DatabaseCheck(JdbcTemplate jdbc, @Value("${clinica.database.grants}") String grants,
                         @Value("${clinica.database.owner-password}") String ownerPassword) {
        if (!ownerPassword.isBlank()) {
            throw new DatabaseNotReadyException("The running application must not have the database owner's password.",
                    "Remove DB_OWNER_PASSWORD (and CLINICA_OWNER_PASSWORD, if it is there) from backend/.env. "
                            + "Keep CLINICA_OWNER_PASSWORD in the .env file in the project's main folder, where only the update command reads it.");
        }
        if (!DatabaseUpdate.fingerprint(grants).equals(installedFingerprint(jdbc))) {
            throw new DatabaseNotReadyException("The database tables do not match this version of the application.",
                    "Run this once in the backend folder, then start the application again:\n"
                            + "  Windows:      .\\mvnw.cmd spring-boot:run \"-Dspring-boot.run.arguments=update-database\"\n"
                            + "  Linux, macOS: ./mvnw spring-boot:run \"-Dspring-boot.run.arguments=update-database\"");
        }
    }

    private static String installedFingerprint(JdbcTemplate jdbc) {
        try {
            return jdbc.queryForObject("SELECT fingerprint FROM schema_version WHERE id = 1", String.class);
        } catch (EmptyResultDataAccessException | BadSqlGrammarException neverUpdated) {
            return null; // no row, or no such table yet
        }
    }
}
