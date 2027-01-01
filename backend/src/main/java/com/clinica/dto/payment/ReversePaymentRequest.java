package com.clinica.dto.payment;

import com.clinica.model.payment.ReversalType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** What a receptionist asks for; an admin decides it. */
public record ReversePaymentRequest(@NotNull ReversalType type, @NotBlank @Size(max = 255) String reason) {
}
