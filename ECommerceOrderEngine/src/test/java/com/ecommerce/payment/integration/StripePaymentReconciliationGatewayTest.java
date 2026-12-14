
package com.ecommerce.payment.integration;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class StripePaymentReconciliationGatewayTest {

    private StripePaymentReconciliationGateway gateway;

    @BeforeEach
    void setUp() {
        // Dummy test key: these tests do not contact Stripe.
        gateway = new StripePaymentReconciliationGateway(
                "sk_test_dummy"
        );
    }

    @Test
    void shouldReturnStripeProvider() {

        assertEquals(
                PaymentProvider.STRIPE,
                gateway.provider()
        );
    }

    @Test
    void shouldReturnInconclusiveWhenSessionIdMissing() {

        ReconciliationResult result = gateway.reconcile(
                "ATT-001",
                null,
                1001L,
                200000L,
                "INR"
        );

        assertEquals(
                ReconciliationOutcome.INCONCLUSIVE,
                result.outcome()
        );

        assertNull(result.providerOrderId());
    }

    @Test
    void shouldRejectInvalidSessionIdentifier() {

        ReconciliationResult result = gateway.reconcile(
                "ATT-001",
                "invalid-session-id",
                1001L,
                200000L,
                "INR"
        );

        assertEquals(
                ReconciliationOutcome.INCONCLUSIVE,
                result.outcome()
        );
    }

    @Test
    void shouldRejectInvalidReconciliationDetails() {

        assertThrows(
                IllegalArgumentException.class,
                () -> gateway.reconcile(
                        null, null, 1001L, 200000L, "INR"
                )
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> gateway.reconcile(
                        "ATT-001", null, 0L, 200000L, "INR"
                )
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> gateway.reconcile(
                        "ATT-001", null, 1001L, -100L, "INR"
                )
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> gateway.reconcile(
                        "ATT-001", null, 1001L, 200000L, "INVALID"
                )
        );
    }
}
