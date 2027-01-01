package com.clinica.dto.patient;

import java.time.Instant;

/**
 * One medical history entry. recordedAt is null, and author "Unknown", for entries written before these were kept.
 * A background entry with current = false was corrected by a later one.
 */
public record HistoryEntryResponse(String text, boolean background, boolean current, String author, Instant recordedAt) {
}
