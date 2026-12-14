package com.ecommerce.payment.integration;

import java.util.Locale;

public record VerifiedPaymentEvent(
        PaymentProvider provider,
        String eventId,
        String eventType,
        String providerOrderId,
        String providerPaymentId,
        long amountMinor,
        String currency,
        PaymentStatus paymentStatus
){
    public VerifiedPaymentEvent{
        if(provider == null){
            throw new IllegalArgumentException("Payment provider is required");
        }

        if(eventId == null || eventId.isBlank()){
            throw new IllegalArgumentException("Webhook event type is required");
        }

        if(providerOrderId == null
            || providerOrderId.isBlank()
        ){
            throw new IllegalArgumentException("Provider checkout/order ID is required");
        }

        if(amountMinor <= 0){
            throw new IllegalArgumentException("Payment amount must be positive");
        }

        if(currency == null || !currency.matches("[A-Za-z]{3}")){
            throw new IllegalArgumentException("Payment status is required");
        }

        if(paymentStatus == PaymentStatus.CAPTURED
            && (providerPaymentId == null
            || providerPaymentId.isBlank()
        )
        ){
            throw new IllegalArgumentException("Captured payment requires a payment ID");
        }

        currency = currency.toUpperCase(Locale.ROOT);

    }
}