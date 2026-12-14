
package com.ecommerce.payment.integration;

import org.springframework.stereotype.Component;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Component
public class PaymentReconciliationGatewayRegistry {

    private final Map<PaymentProvider, PaymentReconciliationGateway>
            gateways = new EnumMap<>(PaymentProvider.class);

    public PaymentReconciliationGatewayRegistry(
            List<PaymentReconciliationGateway> implementations) {

        for (PaymentReconciliationGateway gateway : implementations) {

            Objects.requireNonNull(
                    gateway,
                    "Reconciliation gateway must not be null"
            );

            PaymentProvider provider = Objects.requireNonNull(
                    gateway.provider(),
                    "Payment provider must not be null"
            );

            if (gateways.putIfAbsent(provider, gateway) != null) {
                throw new IllegalStateException(
                        "Duplicate reconciliation gateway: " + provider
                );
            }
        }
    }

    public PaymentReconciliationGateway getGateway(
            PaymentProvider provider) {

        Objects.requireNonNull(
                provider,
                "Payment provider is required"
        );

        PaymentReconciliationGateway gateway =
                gateways.get(provider);

        if (gateway == null) {
            throw new IllegalStateException(
                    "No reconciliation gateway registered for " + provider
            );
        }

        return gateway;
    }
}
