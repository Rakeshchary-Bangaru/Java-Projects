package com.ecommerce.payment.dto;

import com.ecommerce.payment.integration.PaymentProvider;
import jakarta.validation.constraints.NotNull;

public record PaymentInitiationRequest(@NotNull PaymentProvider provider){

}