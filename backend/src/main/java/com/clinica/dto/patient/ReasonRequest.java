package com.clinica.dto.patient;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Why a record should be erased, held, or released from a hold. */
public record ReasonRequest(@NotBlank @Size(max = 255) String reason) {
}
