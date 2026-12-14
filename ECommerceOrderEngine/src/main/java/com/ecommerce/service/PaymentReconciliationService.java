
package com.ecommerce.service;

import com.ecommerce.payment.integration.PaymentReconciliationGateway;
import com.ecommerce.payment.integration.PaymentReconciliationGatewayRegistry;
import com.ecommerce.payment.integration.ReconciliationOutcome;
import com.ecommerce.payment.integration.ReconciliationResult;

import org.springframework.stereotype.Service;

import java.util.Objects;

@Service
public class PaymentReconciliationService {

    private final PaymentReconciliationSnapshotService snapshotService;
    private final PaymentReconciliationGatewayRegistry gatewayRegistry;
    private final PaymentReconciliationPersistenceService persistenceService;

    public PaymentReconciliationService(
            PaymentReconciliationSnapshotService snapshotService,
            PaymentReconciliationGatewayRegistry gatewayRegistry,
            PaymentReconciliationPersistenceService persistenceService) {

        this.snapshotService = snapshotService;
        this.gatewayRegistry = gatewayRegistry;
        this.persistenceService = persistenceService;
    }

    public ReconciliationResult reconcile(String attemptId) {

        // Transaction 1: read the trusted database snapshot.
        var snapshot = snapshotService.load(attemptId);

        PaymentReconciliationGateway gateway =
                gatewayRegistry.getGateway(snapshot.provider());

        // External API call: no surrounding database transaction.
        ReconciliationResult result = Objects.requireNonNull(
                gateway.reconcile(
                        snapshot.attemptId(),
                        snapshot.providerOrderId(),
                        snapshot.orderId(),
                        snapshot.amountMinor(),
                        snapshot.currency()
                ),
                "Provider reconciliation result is required"
        );

        if (result.outcome() != ReconciliationOutcome.FOUND) {
            // Never assume an uncertain lookup means failure.
            return result;
        }

        // Transaction 2: lock and revalidate before persistence.
        persistenceService.persistVerifiedCheckout(
                snapshot,
                result.providerOrderId()
        );

        return result;
    }
}
