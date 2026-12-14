
package com.ecommerce.service;

import com.ecommerce.model.PaymentAttempt;
import com.ecommerce.model.PaymentRefund;
import com.ecommerce.payment.integration.PaymentStatus;
import com.ecommerce.payment.integration.RefundStatus;
import com.ecommerce.repository.SpringDataPaymentAttemptRepository;
import com.ecommerce.repository.SpringDataPaymentRefundRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PaymentRefundAccountingServiceTest {

    private static final long ATTEMPT_ID = 123L;

    @Mock
    private SpringDataPaymentAttemptRepository attemptRepository;

    @Mock
    private SpringDataPaymentRefundRepository refundRepository;

    @Mock
    private PaymentAttempt attempt;

    private PaymentRefundAccountingService service;

    @BeforeEach
    void setUp() {
        service = new PaymentRefundAccountingService(
                attemptRepository,
                refundRepository
        );
    }


    private void setupCapturedPayment() {

        when(attemptRepository.findById(ATTEMPT_ID))
                .thenReturn(Optional.of(attempt));

        when(attempt.getStatus())
                .thenReturn(PaymentStatus.CAPTURED);

        when(attempt.getAmountMinor())
                .thenReturn(79900L);

        /*
         * Currency is not accessed when validation
         * rejects excessive refund commitments early.
         */
        lenient().when(attempt.getCurrency())
                .thenReturn("INR");
    }


    private PaymentRefund createRefund(
            RefundStatus status,
            long amountMinor
    ) {

        PaymentRefund refund = mock(PaymentRefund.class);

        when(refund.getStatus()).thenReturn(status);

        if (status != RefundStatus.FAILED) {
            when(refund.getAmountMinor()).thenReturn(amountMinor);
        }

        return refund;
    }

    /*
     * TEST 1: Partial refund with pending and failed refunds.
     */
    @Test
    void shouldCalculatePartialRefundAndInFlightBalance() {

        setupCapturedPayment();

        PaymentRefund succeeded = createRefund(
                RefundStatus.SUCCEEDED, 29900L
        );

        PaymentRefund pending = createRefund(
                RefundStatus.PENDING, 20000L
        );

        PaymentRefund failed = createRefund(
                RefundStatus.FAILED, 10000L
        );

        when(refundRepository.findByPaymentAttempt_IdOrderByIdAsc(
                ATTEMPT_ID
        )).thenReturn(List.of(succeeded, pending, failed));

        var result = service.calculate(ATTEMPT_ID);

        assertEquals(79900L, result.capturedMinor());
        assertEquals(29900L, result.succeededMinor());
        assertEquals(20000L, result.inFlightMinor());
        assertEquals(30000L, result.availableMinor());

        assertEquals(
                PaymentRefundAccountingService.RefundCoverage.PARTIAL,
                result.coverage()
        );
    }

    /*
     * TEST 2: Successful refunds equal the entire capture.
     */
    @Test
    void shouldRecognizeFullyRefundedPayment() {

        setupCapturedPayment();

        PaymentRefund first = createRefund(
                RefundStatus.SUCCEEDED, 49900L
        );

        PaymentRefund second = createRefund(
                RefundStatus.SUCCEEDED, 30000L
        );

        when(refundRepository.findByPaymentAttempt_IdOrderByIdAsc(
                ATTEMPT_ID
        )).thenReturn(List.of(first, second));

        var result = service.calculate(ATTEMPT_ID);

        assertEquals(79900L, result.succeededMinor());
        assertEquals(0L, result.inFlightMinor());
        assertEquals(0L, result.availableMinor());

        assertEquals(
                PaymentRefundAccountingService.RefundCoverage.FULL,
                result.coverage()
        );
    }

    /*
     * TEST 3: A failed refund does not reserve balance.
     */
    @Test
    void shouldNotCountFailedRefundsAgainstBalance() {

        setupCapturedPayment();

        PaymentRefund failed = createRefund(
                RefundStatus.FAILED, 50000L
        );

        when(refundRepository.findByPaymentAttempt_IdOrderByIdAsc(
                ATTEMPT_ID
        )).thenReturn(List.of(failed));

        var result = service.calculate(ATTEMPT_ID);

        assertEquals(0L, result.succeededMinor());
        assertEquals(0L, result.inFlightMinor());
        assertEquals(79900L, result.availableMinor());

        assertEquals(
                PaymentRefundAccountingService.RefundCoverage.NONE,
                result.coverage()
        );
    }

    /*
     * TEST 4: Refund commitments must not exceed capture.
     */
    @Test
    void shouldRejectRefundCommitmentsAboveCapture() {

        setupCapturedPayment();

        PaymentRefund succeeded = createRefund(
                RefundStatus.SUCCEEDED, 50000L
        );

        PaymentRefund unknown = createRefund(
                RefundStatus.UNKNOWN, 40000L
        );

        when(refundRepository.findByPaymentAttempt_IdOrderByIdAsc(
                ATTEMPT_ID
        )).thenReturn(List.of(succeeded, unknown));

        assertThrows(
                IllegalStateException.class,
                () -> service.calculate(ATTEMPT_ID)
        );
    }
}
