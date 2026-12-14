
package com.ecommerce.service;

import com.ecommerce.model.Order;
import com.ecommerce.model.PaymentAttempt;
import com.ecommerce.payment.integration.CheckoutCreationStatus;
import com.ecommerce.payment.integration.PaymentProvider;
import com.ecommerce.repository.SpringDataPaymentAttemptRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CheckoutCreationClaimServiceTest {

    @Mock
    private SpringDataPaymentAttemptRepository attemptRepository;

    @InjectMocks
    private CheckoutCreationClaimService claimService;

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

    @Test
    void shouldClaimCheckoutCreationSuccessfully() {

        when(attemptRepository.findByAttemptIdForUpdate(ATTEMPT_ID))
                .thenReturn(Optional.of(attempt));

        boolean result = claimService.claim(ATTEMPT_ID);

        assertTrue(result);

        assertEquals(
                CheckoutCreationStatus.IN_PROGRESS,
                attempt.getCheckoutCreationStatus()
        );

        assertNotNull(attempt.getCheckoutClaimedAt());

        verify(attemptRepository)
                .findByAttemptIdForUpdate(ATTEMPT_ID);
    }

    @Test
    void shouldRejectDuplicateClaim() {

        when(attemptRepository.findByAttemptIdForUpdate(ATTEMPT_ID))
                .thenReturn(Optional.of(attempt));

        boolean firstClaim = claimService.claim(ATTEMPT_ID);
        boolean secondClaim = claimService.claim(ATTEMPT_ID);

        assertTrue(firstClaim);
        assertFalse(secondClaim);

        assertEquals(
                CheckoutCreationStatus.IN_PROGRESS,
                attempt.getCheckoutCreationStatus()
        );

        verify(attemptRepository, times(2))
                .findByAttemptIdForUpdate(ATTEMPT_ID);
    }

    @Test
    void shouldRejectClaimAfterPaymentBecomesPending() {

        attempt.markPending("cs_test_123");

        when(attemptRepository.findByAttemptIdForUpdate(ATTEMPT_ID))
                .thenReturn(Optional.of(attempt));

        boolean result = claimService.claim(ATTEMPT_ID);

        assertFalse(result);

        assertEquals(
                CheckoutCreationStatus.NOT_STARTED,
                attempt.getCheckoutCreationStatus()
        );
    }

    @Test
    void shouldRejectMissingPaymentAttempt() {

        when(attemptRepository.findByAttemptIdForUpdate(ATTEMPT_ID))
                .thenReturn(Optional.empty());

        assertThrows(
                IllegalArgumentException.class,
                () -> claimService.claim(ATTEMPT_ID)
        );
    }

    @Test
    void shouldRejectInvalidAttemptId() {

        assertThrows(
                IllegalArgumentException.class,
                () -> claimService.claim(null)
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> claimService.claim("")
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> claimService.claim("   ")
        );

        verifyNoInteractions(attemptRepository);
    }

    @Test
    void shouldNotModifyStateAfterDuplicateClaim() {

        when(attemptRepository.findByAttemptIdForUpdate(ATTEMPT_ID))
                .thenReturn(Optional.of(attempt));

        assertTrue(claimService.claim(ATTEMPT_ID));

        var originalClaimTime = attempt.getCheckoutClaimedAt();

        assertFalse(claimService.claim(ATTEMPT_ID));

        assertEquals(
                originalClaimTime,
                attempt.getCheckoutClaimedAt()
        );
    }
}
