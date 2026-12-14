
package com.ecommerce.service;

import com.ecommerce.model.PaymentAttempt;
import com.ecommerce.model.PaymentRefund;
import com.ecommerce.payment.integration.RefundGatewayResult;
import com.ecommerce.payment.integration.RefundStatus;
import com.ecommerce.payment.integration.VerifiedRefundSnapshot;
import com.ecommerce.repository.SpringDataPaymentRefundRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PaymentRefundResultServiceTest {

    @Mock
    private SpringDataPaymentRefundRepository repository;

    @Mock
    private PaymentAttempt attempt;

    private PaymentRefundResultService service;
    private PaymentRefund refund;

    @BeforeEach
    void setUp() {

        service = new PaymentRefundResultService(repository);

        when(attempt.getAmountMinor())
                .thenReturn(79900L);

        when(attempt.getCurrency())
                .thenReturn("INR");

        refund = new PaymentRefund(
                attempt,
                29900L,
                "INR",
                "refund-result-test-key"
        );

        lenient().when(
                repository.findByRefundIdForUpdate(
                        refund.getRefundId()
                )
        ).thenReturn(Optional.of(refund));
    }

    private RefundGatewayResult result(RefundStatus status) {
        return new RefundGatewayResult(
                "rfnd_test_456",
                status,
                29900L,
                "INR"
        );
    }

    @Test
    void shouldPersistPendingRefund() {

        refund.claimSubmission();

        var saved = service.recordProviderResult(
                refund.getRefundId(),
                result(RefundStatus.PENDING)
        );

        assertEquals(RefundStatus.PENDING, saved.status());
        assertEquals("rfnd_test_456", saved.providerRefundId());
        assertTrue(saved.changed());

        verify(repository).flush();
    }

    @Test
    void shouldPersistSuccessfulRefund() {

        refund.claimSubmission();

        var saved = service.recordProviderResult(
                refund.getRefundId(),
                result(RefundStatus.SUCCEEDED)
        );

        assertEquals(RefundStatus.SUCCEEDED, saved.status());
        assertEquals(
                "rfnd_test_456",
                refund.getProviderRefundId()
        );

        verify(repository).flush();
    }

    @Test
    void shouldPersistDefinitivelyFailedRefund() {

        refund.claimSubmission();

        var saved = service.recordProviderResult(
                refund.getRefundId(),
                result(RefundStatus.FAILED)
        );

        assertEquals(RefundStatus.FAILED, saved.status());

        assertEquals(
                "rfnd_test_456",
                refund.getProviderRefundId()
        );

        verify(repository).flush();
    }

    @Test
    void shouldRecoverUnknownRefundAfterSuccessConfirmation() {

        refund.claimSubmission();
        refund.markUnknown();

        var saved = service.recordProviderResult(
                refund.getRefundId(),
                result(RefundStatus.SUCCEEDED)
        );

        assertEquals(RefundStatus.SUCCEEDED, saved.status());

        assertTrue(saved.changed());
    }

    @Test
    void shouldRejectConflictingProviderRefundId() {

        refund.claimSubmission();
        refund.markPending("rfnd_original");

        RefundGatewayResult conflicting =
                new RefundGatewayResult(
                        "rfnd_different",
                        RefundStatus.SUCCEEDED,
                        29900L,
                        "INR"
                );

        assertThrows(
                IllegalStateException.class,
                () -> service.recordProviderResult(
                        refund.getRefundId(),
                        conflicting
                )
        );

        assertEquals(RefundStatus.PENDING, refund.getStatus());

        verify(repository, never()).flush();
    }

    @Test
    void shouldNotDowngradeSuccessfulRefundToUnknown() {

        refund.claimSubmission();
        refund.markSucceeded("rfnd_test_456");

        var saved = service.recordUncertainOutcome(
                refund.getRefundId()
        );

        assertEquals(RefundStatus.SUCCEEDED, saved.status());

        assertFalse(saved.changed());

        verify(repository, never()).flush();
    }


    @Test
    void shouldAcceptDuplicateSuccessfulRefundConfirmation() {

        refund.claimSubmission();

        var first = service.recordProviderResult(
                refund.getRefundId(),
                result(RefundStatus.SUCCEEDED)
        );

        var second = service.recordProviderResult(
                refund.getRefundId(),
                result(RefundStatus.SUCCEEDED)
        );

        assertEquals(RefundStatus.SUCCEEDED, first.status());
        assertEquals(RefundStatus.SUCCEEDED, second.status());

        assertTrue(first.changed());
        assertFalse(second.changed());

        verify(repository, times(1)).flush();
    }

    @Test
    void shouldIgnoreDelayedPendingAfterSuccess() {

        refund.claimSubmission();

        service.recordProviderResult(
                refund.getRefundId(),
                result(RefundStatus.SUCCEEDED)
        );

        var delayed = service.recordProviderResult(
                refund.getRefundId(),
                result(RefundStatus.PENDING)
        );

        assertEquals(
                RefundStatus.SUCCEEDED,
                delayed.status()
        );

        assertFalse(delayed.changed());

        verify(repository, times(1)).flush();
    }

    @Test
    void shouldRejectProviderRefundAmountMismatch() {

        refund.claimSubmission();

        RefundGatewayResult invalid =
                new RefundGatewayResult(
                        "rfnd_test_456",
                        RefundStatus.SUCCEEDED,
                        39900L,
                        "INR"
                );

        assertThrows(
                IllegalStateException.class,
                () -> service.recordProviderResult(
                        refund.getRefundId(),
                        invalid
                )
        );

        assertEquals(
                RefundStatus.SUBMITTING,
                refund.getStatus()
        );

        verify(repository, never()).flush();
    }

    @Test
    void shouldRejectProviderRefundCurrencyMismatch() {

        refund.claimSubmission();

        RefundGatewayResult invalid =
                new RefundGatewayResult(
                        "rfnd_test_456",
                        RefundStatus.SUCCEEDED,
                        29900L,
                        "USD"
                );

        assertThrows(
                IllegalStateException.class,
                () -> service.recordProviderResult(
                        refund.getRefundId(),
                        invalid
                )
        );

        assertEquals(
                RefundStatus.SUBMITTING,
                refund.getStatus()
        );

        verify(repository, never()).flush();
    }


    @Test
    void shouldReconcileVerifiedSuccessfulRefund() {

        refund.claimSubmission();
        refund.markPending("rfnd_test_456");

        when(attempt.getProviderPaymentId())
                .thenReturn("pay_test_123");

        VerifiedRefundSnapshot snapshot =
                new VerifiedRefundSnapshot(
                        "rfnd_test_456",
                        "pay_test_123",
                        RefundStatus.SUCCEEDED,
                        29900L,
                        "INR"
                );

        var saved = service.recordVerifiedSnapshot(
                refund.getRefundId(),
                snapshot
        );

        assertEquals(
                RefundStatus.SUCCEEDED,
                saved.status()
        );

        assertTrue(saved.changed());

        verify(repository).flush();
    }

    @Test
    void shouldRejectReconciliationForDifferentPayment() {

        refund.claimSubmission();
        refund.markPending("rfnd_test_456");

        when(attempt.getProviderPaymentId())
                .thenReturn("pay_original");

        VerifiedRefundSnapshot snapshot =
                new VerifiedRefundSnapshot(
                        "rfnd_test_456",
                        "pay_different",
                        RefundStatus.SUCCEEDED,
                        29900L,
                        "INR"
                );

        assertThrows(
                IllegalStateException.class,
                () -> service.recordVerifiedSnapshot(
                        refund.getRefundId(),
                        snapshot
                )
        );

        assertEquals(
                RefundStatus.PENDING,
                refund.getStatus()
        );

        verify(repository, never()).flush();
    }

    @Test
    void shouldRejectReconciliationForDifferentRefundId() {

        refund.claimSubmission();
        refund.markPending("rfnd_original");

        VerifiedRefundSnapshot snapshot =
                new VerifiedRefundSnapshot(
                        "rfnd_different",
                        "pay_test_123",
                        RefundStatus.SUCCEEDED,
                        29900L,
                        "INR"
                );

        assertThrows(
                IllegalStateException.class,
                () -> service.recordVerifiedSnapshot(
                        refund.getRefundId(),
                        snapshot
                )
        );

        assertEquals(
                RefundStatus.PENDING,
                refund.getStatus()
        );

        verify(repository, never()).flush();
    }

    @Test
    void shouldRejectReconciliationAmountMismatch() {

        refund.claimSubmission();
        refund.markPending("rfnd_test_456");

        when(attempt.getProviderPaymentId())
                .thenReturn("pay_test_123");

        VerifiedRefundSnapshot snapshot =
                new VerifiedRefundSnapshot(
                        "rfnd_test_456",
                        "pay_test_123",
                        RefundStatus.SUCCEEDED,
                        39900L,
                        "INR"
                );

        assertThrows(
                IllegalStateException.class,
                () -> service.recordVerifiedSnapshot(
                        refund.getRefundId(),
                        snapshot
                )
        );

        assertEquals(
                RefundStatus.PENDING,
                refund.getStatus()
        );

        verify(repository, never()).flush();
    }


}
