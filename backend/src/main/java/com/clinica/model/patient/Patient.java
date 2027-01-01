package com.clinica.model.patient;

import com.clinica.model.Person;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "patients")
public class Patient extends Person {

    @Column(nullable = false)
    private String ailment;

    @Column(name = "insurance_provider", length = 100)
    private String insuranceProvider; // Optional; null = none / uninsured

    @Column(nullable = false)
    private boolean archived;

    @Column(name = "archived_at")
    private Instant archivedAt;

    @Column(name = "archived_by")
    private Long archivedBy;

    /** Set by the database procedure erase_patient only. */
    @Column(name = "erased_at", insertable = false, updatable = false)
    private Instant erasedAt;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(
            name = "patient_medical_history",
            joinColumns = @JoinColumn(name = "patient_id")
    )
    @OrderColumn(name = "entry_order")
    private List<MedicalHistoryEntry> medicalHistory = new ArrayList<>(); // Private field for sensitive data

    @Override
    public String displayRole() {
        return "Patient";
    }

    public String getAilment() { return ailment; }
    public void setAilment(String ailment) { this.ailment = ailment; }

    public String getInsuranceProvider() { return insuranceProvider; }
    public void setInsuranceProvider(String insuranceProvider) {
        this.insuranceProvider = (insuranceProvider != null && !insuranceProvider.trim().isEmpty())
                ? insuranceProvider.trim() : null;
    }

    public boolean isArchived() { return archived; }

    public void archive(Long byUserId, Instant at) {
        this.archived = true;
        this.archivedAt = at;
        this.archivedBy = byUserId;
    }

    public void restore() {
        this.archived = false;
        this.archivedAt = null;
        this.archivedBy = null;
    }

    public List<MedicalHistoryEntry> getMedicalHistory() {
        return new ArrayList<>(medicalHistory);
    }

    /** The only way history changes: the database refuses UPDATE and DELETE on it (grants.sql). */
    public void addHistoryEntry(MedicalHistoryEntry entry) {
        this.medicalHistory.add(entry);
    }
}