
package com.ecommerce.service;

import com.ecommerce.exception.ResourceNotFoundException;
import com.ecommerce.model.PaymentAttempt;
import com.ecommerce.model.PaymentRefund;
import com.ecommerce.payment.integration.PaymentProvider;
import com.ecommerce.payment.integration.PaymentStatus;
import com.ecommerce.payment.integration.RefundStatus;
import com.ecommerce.repository.SpringDataOrderRepository;
import com.ecommerce.repository.SpringDataPaymentAttemptRepository;
import com.ecommerce.repository.SpringDataPaymentRefundRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import com.ecommerce.exception.RefundNotEligibleException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RootRefundHistoryServiceTest {

    private static final long ORDER_ID = 123L;
    private static final long ATTEMPT_ID = 456L;

    @Mock
    private SpringDataOrderRepository orderRepository;

    @Mock
    private SpringDataPaymentAttemptRepository attemptRepository;

    @Mock
    private SpringDataPaymentRefundRepository refundRepository;

    @Mock
    private PaymentAttempt attempt;

    private RootRefundHistoryService service;

    @BeforeEach
    void setUp() {
        service = new RootRefundHistoryService(
                orderRepository,
                attemptRepository,
                refundRepository
        );
    }

    private void eligibleAttempt() {

        when(orderRepository.existsById(ORDER_ID))
                .thenReturn(true);

        when(attemptRepository.findByOrder_IdOrderByIdDesc(ORDER_ID))
                .thenReturn(List.of(attempt));

        when(attempt.getProvider())
                .thenReturn(PaymentProvider.RAZORPAY);

        when(attempt.getStatus())
                .thenReturn(PaymentStatus.CAPTURED);

        when(attempt.getProviderPaymentId())
                .thenReturn("pay_test_123");

        when(attempt.getId())
                .thenReturn(ATTEMPT_ID);
    }

    @Test
    void shouldReturnRefundHistoryForCapturedPayment() {

        eligibleAttempt();

        PaymentRefund refund = mock(PaymentRefund.class);

        LocalDateTime created =
                LocalDateTime.of(2026, 12, 6, 3, 0);

        LocalDateTime updated =
                LocalDateTime.of(2026, 12, 6, 3, 5);

        when(refund.getRefundId())
                .thenReturn("local-refund-123");

        when(refund.getProviderRefundId())
                .thenReturn("rfnd_test_123");

        when(refund.getAmountMinor())
                .thenReturn(29900L);

        when(refund.getCurrency())
                .thenReturn("INR");

        when(refund.getStatus())
                .thenReturn(RefundStatus.SUCCEEDED);

        when(refund.getCreatedAt())
                .thenReturn(created);

        when(refund.getUpdatedAt())
                .thenReturn(updated);

        when(refundRepository.findByPaymentAttempt_IdOrderByIdAsc(
                ATTEMPT_ID
        )).thenReturn(List.of(refund));

        var history = service.getHistory(ORDER_ID);

        assertEquals(1, history.size());

        var item = history.get(0);

        assertEquals("local-refund-123", item.refundId());
        assertEquals("rfnd_test_123", item.providerRefundId());
        assertEquals(29900L, item.amountMinor());
        assertEquals("INR", item.currency());
        assertEquals(RefundStatus.SUCCEEDED, item.status());

        assertEquals(
                ZoneOffset.UTC,
                item.createdAt().getOffset()
        );

        assertEquals(
                ZoneOffset.UTC,
                item.updatedAt().getOffset()
        );

        verify(refundRepository)
                .findByPaymentAttempt_IdOrderByIdAsc(ATTEMPT_ID);
    }

    @Test
    void shouldRejectMissingOrder() {

        when(orderRepository.existsById(ORDER_ID))
                .thenReturn(false);

        assertThrows(
                ResourceNotFoundException.class,
                () -> service.getHistory(ORDER_ID)
        );

        verifyNoInteractions(attemptRepository);
        verifyNoInteractions(refundRepository);
    }

    @Test
    void shouldRejectOrderWithoutCapturedRazorpayPayment() {

        when(orderRepository.existsById(ORDER_ID))
                .thenReturn(true);

        when(attemptRepository.findByOrder_IdOrderByIdDesc(ORDER_ID))
                .thenReturn(List.of());

        assertThrows(
                RefundNotEligibleException.class,
                () -> service.getHistory(ORDER_ID)
        );

        verifyNoInteractions(refundRepository);
    }

    @Test
    void shouldRejectMultipleEligibleCapturedPayments() {

        when(orderRepository.existsById(ORDER_ID))
                .thenReturn(true);

        PaymentAttempt first = mock(PaymentAttempt.class);
        PaymentAttempt second = mock(PaymentAttempt.class);

        when(attemptRepository.findByOrder_IdOrderByIdDesc(ORDER_ID))
                .thenReturn(List.of(first, second));

        for (PaymentAttempt candidate : List.of(first, second)) {

            when(candidate.getProvider())
                    .thenReturn(PaymentProvider.RAZORPAY);

            when(candidate.getStatus())
                    .thenReturn(PaymentStatus.CAPTURED);

            when(candidate.getProviderPaymentId())
                    .thenReturn("pay_test_123");
        }

        assertThrows(
                RefundNotEligibleException.class,
                () -> service.getHistory(ORDER_ID)
        );

        verifyNoInteractions(refundRepository);
    }
}
