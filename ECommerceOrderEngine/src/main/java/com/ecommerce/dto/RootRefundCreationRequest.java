
package com.ecommerce.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

public record RootRefundCreationRequest(

        @NotNull(message = "Refund amount is required")
        @Positive(message = "Refund amount must be positive")
        Long amountMinor,

        @NotBlank(message = "Idempotency key is required")
        @Size(
                max = 255,
                message = "Idempotency key must not exceed 255 characters"
        )
        String idempotencyKey
) {}
