package com.clinica.dto.payment;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record RefundRequestBody(@NotBlank @Size(max = 255) String reason) {
}
