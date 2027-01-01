package com.clinica.dto.patient;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** A new background entry. Earlier ones are kept, so nothing can be cleared: to correct one, write what is true now. */
public record MedicalBackgroundRequest(@NotBlank @Size(max = 2000) String background) {
}
