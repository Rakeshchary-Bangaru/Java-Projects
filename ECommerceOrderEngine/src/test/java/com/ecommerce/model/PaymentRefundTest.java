
package com.ecommerce.model;

import com.ecommerce.payment.integration.RefundStatus;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PaymentRefundTest {

    private PaymentRefund refund;

    @BeforeEach
    void setUp() {

        PaymentAttempt attempt = mock(PaymentAttempt.class);

        when(attempt.getAmountMinor()).thenReturn(79900L);
        when(attempt.getCurrency()).thenReturn("INR");

        refund = new PaymentRefund(
                attempt,
                29900L,
                "INR",
                "refund-test-123"
        );
    }

    @Test
    void shouldClaimSubmissionOnlyOnce() {

        assertEquals(
                RefundStatus.RESERVED,
                refund.getStatus()
        );

        assertTrue(refund.claimSubmission());
        assertFalse(refund.claimSubmission());

        assertEquals(
                RefundStatus.SUBMITTING,
                refund.getStatus()
        );
    }

    @Test
    void shouldMoveFromSubmittingToPendingToSucceeded() {

        assertTrue(refund.claimSubmission());

        refund.markPending("rfnd_123");

        assertEquals(
                RefundStatus.PENDING,
                refund.getStatus()
        );

        refund.markSucceeded("rfnd_123");

        assertEquals(
                RefundStatus.SUCCEEDED,
                refund.getStatus()
        );

        assertEquals(
                "rfnd_123",
                refund.getProviderRefundId()
        );
    }

    @Test
    void shouldRecoverUnknownRefundWhenProviderConfirmsSuccess() {

        assertTrue(refund.claimSubmission());

        refund.markUnknown();

        assertEquals(
                RefundStatus.UNKNOWN,
                refund.getStatus()
        );

        refund.markSucceeded("rfnd_reconciled");

        assertEquals(
                RefundStatus.SUCCEEDED,
                refund.getStatus()
        );
    }

    @Test
    void shouldRejectConflictingProviderRefundIds() {

        refund.claimSubmission();
        refund.markPending("rfnd_original");

        assertThrows(
                IllegalStateException.class,
                () -> refund.markSucceeded("rfnd_other")
        );

        assertEquals(
                RefundStatus.PENDING,
                refund.getStatus()
        );

        assertEquals(
                "rfnd_original",
                refund.getProviderRefundId()
        );
    }

    @Test
    void shouldRejectInvalidRefundTransitions() {

        assertThrows(
                IllegalStateException.class,
                () -> refund.markSucceeded("rfnd_invalid")
        );

        assertThrows(
                IllegalStateException.class,
                refund::markFailed
        );

        assertThrows(
                IllegalStateException.class,
                refund::markUnknown
        );

        assertEquals(
                RefundStatus.RESERVED,
                refund.getStatus()
        );
    }
}
