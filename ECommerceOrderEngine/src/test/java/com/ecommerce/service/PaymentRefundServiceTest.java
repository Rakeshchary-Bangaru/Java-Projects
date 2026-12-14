
package com.ecommerce.service;

import com.ecommerce.model.Order;
import com.ecommerce.model.PaymentAttempt;
import com.ecommerce.model.PaymentRefund;

import com.ecommerce.payment.integration.PaymentProvider;
import com.ecommerce.payment.integration.PaymentStatus;
import com.ecommerce.payment.integration.RefundStatus;

import com.ecommerce.payment.integration.VerifiedRefundSnapshot;

import com.ecommerce.repository.SpringDataOrderRepository;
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
import static org.mockito.ArgumentMatchers.*;

@ExtendWith(MockitoExtension.class)
class PaymentRefundServiceTest {

    private static final long ORDER_ID = 1001L;
    private static final long ATTEMPT_ID = 55L;
    private static final long CAPTURED_MINOR = 79900L;

    @Mock
    private SpringDataOrderRepository orderRepository;

    @Mock
    private SpringDataPaymentAttemptRepository attemptRepository;

    @Mock
    private SpringDataPaymentRefundRepository refundRepository;

    @Mock
    private Order order;

    @Mock
    private PaymentAttempt paymentAttempt;

    private PaymentRefundService refundService;

    @BeforeEach
    void setUp() {
        refundService = new PaymentRefundService(
                orderRepository,
                attemptRepository,
                refundRepository
        );
    }

    private void setupCapturedPayment() {

        when(orderRepository.findByIdForUpdate(ORDER_ID))
                .thenReturn(Optional.of(order));

        when(attemptRepository.findByOrder_IdOrderByIdDesc(
                ORDER_ID
        )).thenReturn(List.of(paymentAttempt));

        when(paymentAttempt.getProvider())
                .thenReturn(PaymentProvider.RAZORPAY);

        when(paymentAttempt.getStatus())
                .thenReturn(PaymentStatus.CAPTURED);

        when(paymentAttempt.getProviderPaymentId())
                .thenReturn("pay_test_123");

        // Some test cases reject requests before these
        // fields are needed. Keep the shared fixture flexible.
        lenient().when(paymentAttempt.getId())
                .thenReturn(ATTEMPT_ID);

        lenient().when(paymentAttempt.getAmountMinor())
                .thenReturn(CAPTURED_MINOR);

        lenient().when(paymentAttempt.getCurrency())
                .thenReturn("INR");

        lenient().when(paymentAttempt.getAttemptId())
                .thenReturn("attempt-test-123");

        lenient().when(paymentAttempt.getOrder())
                .thenReturn(order);

        lenient().when(order.getId())
                .thenReturn(ORDER_ID);
    }

    private void setupNoExistingRefunds() {

        when(refundRepository.findByIdempotencyKey(anyString()))
                .thenReturn(Optional.empty());

        when(refundRepository.findByPaymentAttempt_IdOrderByIdAsc(
                ATTEMPT_ID
        )).thenReturn(List.of());

        when(refundRepository.saveAndFlush(
                any(PaymentRefund.class)
        )).thenAnswer(invocation ->
                invocation.getArgument(0)
        );
    }

    @Test
    void shouldReserveFullRefund() {

        setupCapturedPayment();
        setupNoExistingRefunds();

        var result = refundService.reserveRefund(
                ORDER_ID,
                CAPTURED_MINOR,
                "refund-full-001"
        );

        assertTrue(result.newlyReserved());
        assertEquals(ORDER_ID, result.orderId());
        assertEquals(CAPTURED_MINOR, result.amountMinor());
        assertEquals("INR", result.currency());
        assertEquals(RefundStatus.RESERVED, result.status());

        verify(orderRepository).findByIdForUpdate(ORDER_ID);

        verify(refundRepository).saveAndFlush(
                any(PaymentRefund.class)
        );
    }

    @Test
    void shouldReservePartialRefund() {

        setupCapturedPayment();
        setupNoExistingRefunds();

        var result = refundService.reserveRefund(
                ORDER_ID,
                29900L,
                "refund-partial-001"
        );

        assertTrue(result.newlyReserved());
        assertEquals(29900L, result.amountMinor());
        assertEquals(RefundStatus.RESERVED, result.status());
    }

    @Test
    void shouldReturnExistingRefundForSameIdempotencyKey() {

        setupCapturedPayment();

        PaymentRefund existing = mock(PaymentRefund.class);

        when(refundRepository.findByIdempotencyKey(
                "refund-retry-001"
        )).thenReturn(Optional.of(existing));

        when(existing.getPaymentAttempt())
                .thenReturn(paymentAttempt);

        when(existing.getAmountMinor())
                .thenReturn(29900L);

        when(existing.getRefundId())
                .thenReturn("existing-refund-id");

        when(existing.getCurrency())
                .thenReturn("INR");

        when(existing.getStatus())
                .thenReturn(RefundStatus.RESERVED);

        var result = refundService.reserveRefund(
                ORDER_ID,
                29900L,
                "refund-retry-001"
        );

        assertFalse(result.newlyReserved());

        assertEquals(
                "existing-refund-id",
                result.refundId()
        );

        verify(refundRepository, never()).saveAndFlush(
                any(PaymentRefund.class)
        );
    }

    @Test
    void shouldRejectRefundExceedingRemainingBalance() {

        setupCapturedPayment();

        PaymentRefund existing = mock(PaymentRefund.class);

        when(refundRepository.findByIdempotencyKey(
                "refund-second-001"
        )).thenReturn(Optional.empty());

        when(refundRepository.findByPaymentAttempt_IdOrderByIdAsc(
                ATTEMPT_ID
        )).thenReturn(List.of(existing));

        when(existing.getStatus())
                .thenReturn(RefundStatus.RESERVED);

        when(existing.getAmountMinor())
                .thenReturn(50000L);

        IllegalStateException exception = assertThrows(
                IllegalStateException.class,
                () -> refundService.reserveRefund(
                        ORDER_ID,
                        30000L,
                        "refund-second-001"
                )
        );

        assertTrue(
                exception.getMessage().contains(
                        "remaining refundable amount"
                )
        );

        verify(refundRepository, never()).saveAndFlush(
                any(PaymentRefund.class)
        );
    }

    @Test
    void shouldExcludeDefinitivelyFailedRefunds() {

        setupCapturedPayment();

        PaymentRefund failedRefund = mock(PaymentRefund.class);

        when(refundRepository.findByIdempotencyKey(
                "refund-after-failure"
        )).thenReturn(Optional.empty());

        when(refundRepository.findByPaymentAttempt_IdOrderByIdAsc(
                ATTEMPT_ID
        )).thenReturn(List.of(failedRefund));

        when(failedRefund.getStatus())
                .thenReturn(RefundStatus.FAILED);

        when(refundRepository.saveAndFlush(
                any(PaymentRefund.class)
        )).thenAnswer(invocation ->
                invocation.getArgument(0)
        );

        var result = refundService.reserveRefund(
                ORDER_ID,
                CAPTURED_MINOR,
                "refund-after-failure"
        );

        assertTrue(result.newlyReserved());

        verify(refundRepository).saveAndFlush(
                any(PaymentRefund.class)
        );
    }

    @Test
    void shouldRejectPaymentThatIsNotCaptured() {

        when(orderRepository.findByIdForUpdate(ORDER_ID))
                .thenReturn(Optional.of(order));

        when(attemptRepository.findByOrder_IdOrderByIdDesc(
                ORDER_ID
        )).thenReturn(List.of(paymentAttempt));

        when(paymentAttempt.getProvider())
                .thenReturn(PaymentProvider.RAZORPAY);

        when(paymentAttempt.getStatus())
                .thenReturn(PaymentStatus.PENDING);

        assertThrows(
                IllegalStateException.class,
                () -> refundService.reserveRefund(
                        ORDER_ID,
                        10000L,
                        "refund-not-captured"
                )
        );

        verifyNoInteractions(refundRepository);
    }


    @Test
    void shouldAllowAnotherRefundAfterPartialRefund() {

        setupCapturedPayment();

        // The payment was previously partially refunded.
        when(paymentAttempt.getStatus())
                .thenReturn(PaymentStatus.PARTIALLY_REFUNDED);

        PaymentRefund previousRefund = mock(PaymentRefund.class);

        when(refundRepository.findByIdempotencyKey(
                "refund-remaining"
        )).thenReturn(Optional.empty());

        when(refundRepository.findByPaymentAttempt_IdOrderByIdAsc(
                ATTEMPT_ID
        )).thenReturn(List.of(previousRefund));

        when(previousRefund.getStatus())
                .thenReturn(RefundStatus.SUCCEEDED);

        // Original payment: 79900 paise.
        // Already refunded: 29900 paise.
        when(previousRefund.getAmountMinor())
                .thenReturn(29900L);

        when(refundRepository.saveAndFlush(
                any(PaymentRefund.class)
        )).thenAnswer(invocation ->
                invocation.getArgument(0)
        );

        var result = refundService.reserveRefund(
                ORDER_ID,
                50000L,
                "refund-remaining"
        );

        assertTrue(result.newlyReserved());
        assertEquals(50000L, result.amountMinor());
        assertEquals(RefundStatus.RESERVED, result.status());

        verify(refundRepository).saveAndFlush(
                any(PaymentRefund.class)
        );
    }



}
