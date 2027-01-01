package com.clinica.dto.payment;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** VOID: recorded by mistake. REFUND is refused and logged: it needs a refund request and an admin's approval. */
public record ReversePaymentRequest(@NotNull Type type, @NotBlank @Size(max = 255) String reason) {

    public enum Type { VOID, REFUND }
}
