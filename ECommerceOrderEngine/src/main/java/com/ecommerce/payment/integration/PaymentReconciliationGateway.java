package com.ecommerce.payment.integration;

public interface PaymentReconciliationGateway{
    PaymentProvider provider();

    ReconciliationResult reconcile(
            String attemptId,
            String providerOrderId,
            long orderId,
            long amountMinor,
            String currency
    );
}