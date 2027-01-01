package com.clinica.model.patient;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.time.Instant;

/** One entry of a patient's medical history. Entries are only ever added; a correction is a new entry. */
@Embeddable
public class MedicalHistoryEntry {

    private static final String BACKGROUND_PREFIX = "Medical Background: ";

    @Column(name = "entry", columnDefinition = "TEXT", nullable = false)
    private String entry;

    /** Author and time are null on entries written before they were recorded. */
    @Column(name = "author_user_id")
    private Long authorUserId;

    @Column(name = "author_doctor_id")
    private Long authorDoctorId;

    @Column(name = "author_name", length = 100)
    private String authorName;

    @Column(name = "recorded_at")
    private Instant recordedAt;

    protected MedicalHistoryEntry() {
    }

    public MedicalHistoryEntry(String entry, Long authorUserId, Long authorDoctorId, String authorName, Instant recordedAt) {
        this.entry = entry;
        this.authorUserId = authorUserId;
        this.authorDoctorId = authorDoctorId;
        this.authorName = authorName;
        this.recordedAt = recordedAt;
    }

    public static String asBackground(String text) {
        return BACKGROUND_PREFIX + text;
    }

    public static boolean isBackground(String entry) {
        return entry.startsWith("Medical Background:") || entry.startsWith("Initial Background:");
    }

    public boolean isBackground() { return isBackground(entry); }

    /** The entry without the marker that makes it a background. */
    public String text() {
        return isBackground() ? entry.substring(entry.indexOf(':') + 1).trim() : entry;
    }

    public String getAuthorName() { return authorName; }
    public Instant getRecordedAt() { return recordedAt; }
}
