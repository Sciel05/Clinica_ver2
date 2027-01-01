package com.clinica.dto.admin;

import java.time.Instant;

/** When an audit checkpoint was last saved (null: never), and whether it is time for a new one. */
public record CheckpointStatusResponse(Instant lastSavedAt, int everyDays, boolean due) {
}
