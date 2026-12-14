package com.ecommerce.payment.integration;

public interface PaymentGateway {
    PaymentProvider provider();

    CheckoutSession createCheckout(CheckoutCommand command);

    ProviderPaymentStatus getPaymentStatus(String providerPaymentId);
}