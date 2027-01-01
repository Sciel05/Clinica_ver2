package com.clinica.dto.patient;

import java.time.Instant;

/** Empty text and no times: there is no draft. */
public record NoteDraftResponse(String text, Instant savedAt, Instant expiresAt) {

    public static final NoteDraftResponse NONE = new NoteDraftResponse("", null, null);
}
