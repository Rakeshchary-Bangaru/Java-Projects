
package com.ecommerce.payment.integration.razorpay;

import com.ecommerce.payment.integration.RefundStatus;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RazorpayRefundWebhookParserTest {

    private final RazorpayRefundWebhookParser parser =
            new RazorpayRefundWebhookParser();

    private String payload(
            String eventType,
            String refundStatus
    ) {
        return """
                {
                  "entity": "event",
                  "event": "%s",
                  "payload": {
                    "refund": {
                      "entity": {
                        "id": "rfnd_test_456",
                        "entity": "refund",
                        "payment_id": "pay_test_123",
                        "amount": 29900,
                        "currency": "INR",
                        "status": "%s",
                        "notes": {
                          "ecommerce_refund_id": "local-123"
                        }
                      }
                    }
                  }
                }
                """.formatted(eventType, refundStatus);
    }

    @Test
    void shouldParseProcessedRefundWebhook()
            throws Exception {

        var result = parser.parse(
                payload("refund.processed", "processed"),
                "evt_refund_processed_123"
        );

        assertEquals(
                RefundStatus.SUCCEEDED,
                result.snapshot().status()
        );

        assertEquals(
                "local-123",
                result.snapshot().localRefundId()
        );

        assertEquals(
                "pay_test_123",
                result.snapshot().providerPaymentId()
        );

        assertEquals(29900L, result.snapshot().amountMinor());
    }

    @Test
    void shouldParseFailedRefundWebhook()
            throws Exception {

        var result = parser.parse(
                payload("refund.failed", "failed"),
                "evt_refund_failed_123"
        );

        assertEquals(
                RefundStatus.FAILED,
                result.snapshot().status()
        );
    }

    @Test
    void shouldRejectConflictingWebhookStatus() {

        assertThrows(
                IllegalStateException.class,
                () -> parser.parse(
                        payload("refund.processed", "failed"),
                        "evt_conflict_123"
                )
        );
    }

    @Test
    void shouldRejectUnsupportedRefundEvent() {

        assertThrows(
                IllegalStateException.class,
                () -> parser.parse(
                        payload("refund.speed_changed", "pending"),
                        "evt_unsupported_123"
                )
        );
    }
}
