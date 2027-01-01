package com.clinica.dto.admin;

import jakarta.validation.constraints.NotNull;
import java.time.Instant;

/**
 * The newest audit row at one moment, for the admin to keep outside the system. The seal is an HMAC over the other
 * fields, so an edited copy is recognised.
 */
public record AuditCheckpoint(@NotNull Long rowId, @NotNull String rowHash, @NotNull Instant takenAt, @NotNull String seal) {
}
