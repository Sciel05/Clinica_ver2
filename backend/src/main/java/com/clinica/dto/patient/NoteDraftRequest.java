package com.clinica.dto.patient;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Blank text deletes the draft. */
public record NoteDraftRequest(@NotNull @Size(max = 2000) String text) {
}
