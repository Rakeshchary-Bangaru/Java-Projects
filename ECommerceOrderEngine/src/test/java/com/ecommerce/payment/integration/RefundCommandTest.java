
package com.ecommerce.payment.integration;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RefundCommandTest {

    private RefundCommand validCommand() {
        return new RefundCommand(
                "refund-local-123",
                "pay_test_123",
                "refund-key-12345",
                29900L,
                "INR"
        );
    }

    @Test
    void shouldAcceptValidRefundCommand() {
        RefundCommand command = validCommand();

        assertEquals(29900L, command.amountMinor());
        assertEquals("INR", command.currency());
        assertEquals(
                "pay_test_123",
                command.providerPaymentId()
        );
    }

    @Test
    void shouldRejectInvalidPaymentId() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new RefundCommand(
                        "refund-local-123",
                        "order_test_123",
                        "refund-key-12345",
                        29900L,
                        "INR"
                )
        );
    }

    @Test
    void shouldRejectInvalidIdempotencyKey() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new RefundCommand(
                        "refund-local-123",
                        "pay_test_123",
                        "invalid key!",
                        29900L,
                        "INR"
                )
        );
    }

    @Test
    void shouldRejectInvalidRefundAmount() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new RefundCommand(
                        "refund-local-123",
                        "pay_test_123",
                        "refund-key-12345",
                        0L,
                        "INR"
                )
        );
    }
}
