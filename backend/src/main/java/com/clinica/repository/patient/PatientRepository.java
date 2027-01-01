package com.clinica.repository.patient;

import com.clinica.model.patient.Patient;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface PatientRepository extends JpaRepository<Patient, Long> {
    boolean existsByNameIgnoreCaseAndContact(String name, String contact);
    Optional<Patient> findByNameIgnoreCaseAndContact(String name, String contact);
    List<Patient> findByArchivedAndErasedAtIsNull(boolean archived);
    Optional<Patient> findByIdAndErasedAtIsNull(Long id);

    /** For changes: waits for an erasure in progress, so that old details are not written back over an erased record. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Patient p where p.id = :id and p.erasedAt is null")
    Optional<Patient> findByIdForUpdate(@Param("id") Long id);
}
