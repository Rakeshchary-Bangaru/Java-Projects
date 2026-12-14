
package com.ecommerce.service;

import com.ecommerce.model.Order;
import com.ecommerce.model.PaymentAttempt;
import com.ecommerce.payment.integration.CheckoutCreationStatus;
import com.ecommerce.payment.integration.CheckoutSession;
import com.ecommerce.payment.integration.PaymentProvider;
import com.ecommerce.payment.integration.PaymentStatus;
import com.ecommerce.repository.SpringDataPaymentAttemptRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CheckoutResultPersistenceServiceTest {

    @Mock
    private SpringDataPaymentAttemptRepository attemptRepository;

    @InjectMocks
    private CheckoutResultPersistenceService persistenceService;

    private PaymentAttempt attempt;

    private static final String ATTEMPT_ID = "attempt-123";

    @BeforeEach
    void setUp() {

        Order order = mock(Order.class);

        attempt = new PaymentAttempt(
                order,
                PaymentProvider.STRIPE,
                200000L,
                "INR"
        );
    }

    private CheckoutSession stripeSession(String sessionId) {

        return new CheckoutSession(
                PaymentProvider.STRIPE,
                sessionId,
                "https://checkout.stripe.com/test",
                null,
                Map.of()
        );
    }

    private void mockAttemptLookup() {

        when(attemptRepository.findByAttemptIdForUpdate(ATTEMPT_ID))
                .thenReturn(Optional.of(attempt));
    }

    @Test
    void shouldPersistCheckoutResultSuccessfully() {

        attempt.claimCheckoutCreation();
        mockAttemptLookup();

        persistenceService.saveCheckoutResult(
                ATTEMPT_ID,
                stripeSession("cs_test_123")
        );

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
    void shouldAllowDuplicateResultWithSameProviderId() {

        attempt.claimCheckoutCreation();
        mockAttemptLookup();

        persistenceService.saveCheckoutResult(
                ATTEMPT_ID,
                stripeSession("cs_test_123")
        );

        assertDoesNotThrow(() ->
                persistenceService.saveCheckoutResult(
                        ATTEMPT_ID,
                        stripeSession("cs_test_123")
                )
        );

        assertEquals(
                "cs_test_123",
                attempt.getProviderOrderId()
        );

        assertEquals(
                PaymentStatus.PENDING,
                attempt.getStatus()
        );
    }

    @Test
    void shouldRejectConflictingProviderCheckoutId() {

        attempt.claimCheckoutCreation();
        mockAttemptLookup();

        persistenceService.saveCheckoutResult(
                ATTEMPT_ID,
                stripeSession("cs_test_123")
        );

        assertThrows(
                IllegalStateException.class,
                () -> persistenceService.saveCheckoutResult(
                        ATTEMPT_ID,
                        stripeSession("cs_test_999")
                )
        );

        assertEquals(
                "cs_test_123",
                attempt.getProviderOrderId()
        );
    }

    @Test
    void shouldRejectMismatchedPaymentProvider() {

        attempt.claimCheckoutCreation();
        mockAttemptLookup();

        CheckoutSession razorpaySession = new CheckoutSession(
                PaymentProvider.RAZORPAY,
                "order_test_123",
                null,
                "rzp_test_public",
                Map.of()
        );

        assertThrows(
                IllegalStateException.class,
                () -> persistenceService.saveCheckoutResult(
                        ATTEMPT_ID,
                        razorpaySession
                )
        );

        assertEquals(
                CheckoutCreationStatus.IN_PROGRESS,
                attempt.getCheckoutCreationStatus()
        );
    }

    @Test
    void shouldRejectCheckoutResultWithoutClaim() {

        mockAttemptLookup();

        assertThrows(
                IllegalStateException.class,
                () -> persistenceService.saveCheckoutResult(
                        ATTEMPT_ID,
                        stripeSession("cs_test_123")
                )
        );

        assertEquals(
                CheckoutCreationStatus.NOT_STARTED,
                attempt.getCheckoutCreationStatus()
        );

        assertEquals(
                PaymentStatus.CREATED,
                attempt.getStatus()
        );
    }

    @Test
    void shouldRejectMissingPaymentAttempt() {

        when(attemptRepository.findByAttemptIdForUpdate(ATTEMPT_ID))
                .thenReturn(Optional.empty());

        assertThrows(
                IllegalArgumentException.class,
                () -> persistenceService.saveCheckoutResult(
                        ATTEMPT_ID,
                        stripeSession("cs_test_123")
                )
        );
    }

    @Test
    void shouldRejectInvalidArguments() {

        assertThrows(
                IllegalArgumentException.class,
                () -> persistenceService.saveCheckoutResult(
                        null,
                        stripeSession("cs_test_123")
                )
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> persistenceService.saveCheckoutResult(
                        "",
                        stripeSession("cs_test_123")
                )
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> persistenceService.saveCheckoutResult(
                        ATTEMPT_ID,
                        null
                )
        );

        verifyNoInteractions(attemptRepository);
    }
}
