
package com.ecommerce.service;

import com.ecommerce.model.PaymentAttempt;
import com.ecommerce.model.PaymentRefund;

import com.ecommerce.payment.integration.PaymentProvider;
import com.ecommerce.payment.integration.PaymentStatus;
import com.ecommerce.payment.integration.RefundStatus;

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
class PaymentRefundSubmissionServiceTest {

    @Mock
    private SpringDataPaymentRefundRepository repository;

    @Mock
    private PaymentAttempt attempt;

    private PaymentRefundSubmissionService service;

    private PaymentRefund refund;

    @BeforeEach
    void setUp() {

        service = new PaymentRefundSubmissionService(
                repository
        );

        lenient().when(attempt.getAmountMinor())
                .thenReturn(79900L);

        lenient().when(attempt.getCurrency())
                .thenReturn("INR");

        refund = new PaymentRefund(
                attempt,
                29900L,
                "INR",
                "refund-idempotency-test"
        );
    }

    private void setupEligiblePayment() {

        when(attempt.getProvider())
                .thenReturn(PaymentProvider.RAZORPAY);

        when(attempt.getStatus())
                .thenReturn(PaymentStatus.CAPTURED);

        when(attempt.getProviderPaymentId())
                .thenReturn("pay_captured_123");

        when(repository.findByRefundIdForUpdate(
                refund.getRefundId()
        )).thenReturn(Optional.of(refund));
    }

    @Test
    void shouldClaimReservedRefund() {

        setupEligiblePayment();

        var result = service.claimSubmission(
                refund.getRefundId()
        );

        assertTrue(result.newlyClaimed());

        assertEquals(
                RefundStatus.SUBMITTING,
                result.status()
        );

        assertEquals(
                "pay_captured_123",
                result.providerPaymentId()
        );

        assertEquals(29900L, result.amountMinor());

        verify(repository).flush();
    }

    @Test
    void shouldNotClaimSameRefundTwice() {

        setupEligiblePayment();

        var first = service.claimSubmission(
                refund.getRefundId()
        );

        var second = service.claimSubmission(
                refund.getRefundId()
        );

        assertTrue(first.newlyClaimed());
        assertFalse(second.newlyClaimed());

        assertEquals(
                RefundStatus.SUBMITTING,
                refund.getStatus()
        );
    }

    @Test
    void shouldNotResubmitUnknownRefund() {

        setupEligiblePayment();

        refund.claimSubmission();
        refund.markUnknown();

        var result = service.claimSubmission(
                refund.getRefundId()
        );

        assertFalse(result.newlyClaimed());

        assertEquals(
                RefundStatus.UNKNOWN,
                result.status()
        );
    }

    @Test
    void shouldRejectUncapturedPayment() {

        when(repository.findByRefundIdForUpdate(
                refund.getRefundId()
        )).thenReturn(Optional.of(refund));

        when(attempt.getProvider())
                .thenReturn(PaymentProvider.RAZORPAY);

        when(attempt.getStatus())
                .thenReturn(PaymentStatus.PENDING);

        assertThrows(
                IllegalStateException.class,
                () -> service.claimSubmission(
                        refund.getRefundId()
                )
        );

        assertEquals(
                RefundStatus.RESERVED,
                refund.getStatus()
        );

        verify(repository, never()).flush();
    }
}
