
package com.ecommerce.model;

import com.ecommerce.payment.integration.CheckoutCreationStatus;
import com.ecommerce.payment.integration.PaymentProvider;
import com.ecommerce.payment.integration.PaymentStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

class PaymentAttemptTest {

    private Order order;

    @BeforeEach
    void setUp() {
        order = mock(Order.class);
    }

    private PaymentAttempt createAttempt() {
        return new PaymentAttempt(
                order,
                PaymentProvider.STRIPE,
                200000L,
                "INR"
        );
    }

    @Test
    void shouldCreatePaymentAttemptWithInitialValues() {

        PaymentAttempt attempt = createAttempt();

        assertNotNull(attempt.getAttemptId());
        assertNotNull(attempt.getIdempotencyKey());

        assertEquals(
                "checkout-" + attempt.getAttemptId(),
                attempt.getIdempotencyKey()
        );

        assertEquals(PaymentStatus.CREATED, attempt.getStatus());
        assertEquals(PaymentProvider.STRIPE, attempt.getProvider());
        assertEquals(200000L, attempt.getAmountMinor());
        assertEquals("INR", attempt.getCurrency());
        assertSame(order, attempt.getOrder());

        assertNotNull(attempt.getCreatedAt());
        assertNotNull(attempt.getUpdatedAt());
    }

    @Test
    void shouldGenerateUniqueIdsForDifferentAttempts() {

        PaymentAttempt first = createAttempt();
        PaymentAttempt second = createAttempt();

        assertNotEquals(first.getAttemptId(), second.getAttemptId());
        assertNotEquals(
                first.getIdempotencyKey(),
                second.getIdempotencyKey()
        );
    }

    @Test
    void shouldNormalizeCurrencyToUppercase() {

        PaymentAttempt attempt = new PaymentAttempt(
                order,
                PaymentProvider.RAZORPAY,
                200000L,
                "inr"
        );

        assertEquals("INR", attempt.getCurrency());
    }

    @Test
    void shouldRejectInvalidAmount() {

        assertThrows(
                IllegalArgumentException.class,
                () -> new PaymentAttempt(
                        order,
                        PaymentProvider.STRIPE,
                        0L,
                        "INR"
                )
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> new PaymentAttempt(
                        order,
                        PaymentProvider.STRIPE,
                        -100L,
                        "INR"
                )
        );
    }

    @Test
    void shouldRejectInvalidConstructorArguments() {

        assertThrows(
                IllegalArgumentException.class,
                () -> new PaymentAttempt(
                        null,
                        PaymentProvider.STRIPE,
                        200000L,
                        "INR"
                )
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> new PaymentAttempt(
                        order,
                        null,
                        200000L,
                        "INR"
                )
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> new PaymentAttempt(
                        order,
                        PaymentProvider.STRIPE,
                        200000L,
                        "INVALID"
                )
        );
    }

    @Test
    void shouldMarkPaymentPending() {

        PaymentAttempt attempt = createAttempt();

        attempt.markPending("cs_test_123");

        assertEquals(PaymentStatus.PENDING, attempt.getStatus());
        assertEquals("cs_test_123", attempt.getProviderOrderId());
    }

    @Test
    void shouldRejectPendingTransitionWithoutProviderId() {

        PaymentAttempt attempt = createAttempt();

        assertThrows(
                IllegalArgumentException.class,
                () -> attempt.markPending("")
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> attempt.markPending(null)
        );

        assertEquals(PaymentStatus.CREATED, attempt.getStatus());
    }

    @Test
    void shouldCapturePendingPayment() {

        PaymentAttempt attempt = createAttempt();

        attempt.markPending("cs_test_123");
        attempt.markCaptured("pi_test_456");

        assertEquals(PaymentStatus.CAPTURED, attempt.getStatus());
        assertEquals(
                "pi_test_456",
                attempt.getProviderPaymentId()
        );
    }

    @Test
    void shouldAllowDuplicateCaptureWithSamePaymentId() {

        PaymentAttempt attempt = createAttempt();

        attempt.markPending("cs_test_123");
        attempt.markCaptured("pi_test_456");

        assertDoesNotThrow(
                () -> attempt.markCaptured("pi_test_456")
        );

        assertEquals(PaymentStatus.CAPTURED, attempt.getStatus());
    }

    @Test
    void shouldRejectCaptureWithDifferentPaymentId() {

        PaymentAttempt attempt = createAttempt();

        attempt.markPending("cs_test_123");
        attempt.markCaptured("pi_test_456");

        assertThrows(
                IllegalStateException.class,
                () -> attempt.markCaptured("pi_test_999")
        );

        assertEquals(
                "pi_test_456",
                attempt.getProviderPaymentId()
        );
    }

    @Test
    void shouldRejectCaptureBeforeCheckoutCreation() {

        PaymentAttempt attempt = createAttempt();

        assertThrows(
                IllegalStateException.class,
                () -> attempt.markCaptured("pi_test_456")
        );

        assertEquals(PaymentStatus.CREATED, attempt.getStatus());
    }

    @Test
    void shouldMarkCreatedAttemptFailed() {

        PaymentAttempt attempt = createAttempt();

        attempt.markFailed();

        assertEquals(PaymentStatus.FAILED, attempt.getStatus());
    }

    @Test
    void shouldNotFailCapturedPayment() {

        PaymentAttempt attempt = createAttempt();

        attempt.markPending("cs_test_123");
        attempt.markCaptured("pi_test_456");

        assertThrows(
                IllegalStateException.class,
                attempt::markFailed
        );

        assertEquals(PaymentStatus.CAPTURED, attempt.getStatus());
    }

    @Test
    void shouldRejectRepeatedPendingTransition() {

        PaymentAttempt attempt = createAttempt();

        attempt.markPending("cs_test_123");

        assertThrows(
                IllegalStateException.class,
                () -> attempt.markPending("cs_test_999")
        );

        assertEquals("cs_test_123", attempt.getProviderOrderId());
    }



    @Test
    void shouldMarkCheckoutCreationUnknown() {

        PaymentAttempt attempt = createAttempt();

        assertTrue(attempt.claimCheckoutCreation());

        attempt.markCheckoutCreationUnknown();

        assertEquals(
                CheckoutCreationStatus.UNKNOWN,
                attempt.getCheckoutCreationStatus()
        );

        assertEquals(
                PaymentStatus.CREATED,
                attempt.getStatus()
        );
    }

    @Test
    void shouldCompleteCheckoutAfterUnknownWithRecoveredResult() {

        PaymentAttempt attempt = createAttempt();

        attempt.claimCheckoutCreation();
        attempt.markCheckoutCreationUnknown();

        // Represents a provider result already verified
        // by a future reconciliation component.
        attempt.completeCheckoutCreation("cs_test_123");

        assertEquals(
                CheckoutCreationStatus.COMPLETED,
                attempt.getCheckoutCreationStatus()
        );

        assertEquals(
                PaymentStatus.PENDING,
                attempt.getStatus()
        );

        assertEquals(
                "cs_test_123",
                attempt.getProviderOrderId()
        );
    }

    @Test
    void shouldRejectCheckoutClaimWhileOutcomeUnknown() {

        PaymentAttempt attempt = createAttempt();

        attempt.claimCheckoutCreation();
        attempt.markCheckoutCreationUnknown();

        assertFalse(attempt.claimCheckoutCreation());

        assertEquals(
                CheckoutCreationStatus.UNKNOWN,
                attempt.getCheckoutCreationStatus()
        );
    }

    @Test
    void shouldRejectConflictingRecoveredCheckoutId() {

        PaymentAttempt attempt = createAttempt();

        attempt.claimCheckoutCreation();
        attempt.completeCheckoutCreation("cs_test_123");

        assertThrows(
                IllegalStateException.class,
                () -> attempt.completeCheckoutCreation("cs_test_999")
        );

        assertEquals(
                "cs_test_123",
                attempt.getProviderOrderId()
        );
    }

}
