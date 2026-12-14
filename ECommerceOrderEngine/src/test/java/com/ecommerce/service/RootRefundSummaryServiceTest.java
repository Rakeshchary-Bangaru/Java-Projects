
package com.ecommerce.service;

import com.ecommerce.exception.ResourceNotFoundException;
import com.ecommerce.model.PaymentAttempt;
import com.ecommerce.payment.integration.PaymentProvider;
import com.ecommerce.payment.integration.PaymentStatus;
import com.ecommerce.repository.SpringDataOrderRepository;
import com.ecommerce.repository.SpringDataPaymentAttemptRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import com.ecommerce.exception.RefundNotEligibleException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RootRefundSummaryServiceTest {

    private static final long ORDER_ID = 123L;
    private static final long ATTEMPT_ID = 456L;

    @Mock
    private SpringDataOrderRepository orderRepository;

    @Mock
    private SpringDataPaymentAttemptRepository attemptRepository;

    @Mock
    private PaymentRefundAccountingService accountingService;

    @Mock
    private PaymentAttempt attempt;

    private RootRefundSummaryService service;

    @BeforeEach
    void setUp() {
        service = new RootRefundSummaryService(
                orderRepository,
                attemptRepository,
                accountingService
        );
    }

    private void setupEligibleAttempt() {

        when(orderRepository.existsById(ORDER_ID))
                .thenReturn(true);

        when(attemptRepository.findByOrder_IdOrderByIdDesc(
                ORDER_ID
        )).thenReturn(List.of(attempt));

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
    void shouldReturnRefundSummaryForCapturedPayment() {

        setupEligibleAttempt();

        var accounting =
                new PaymentRefundAccountingService.RefundAccountingSummary(
                        ATTEMPT_ID,
                        "INR",
                        79900L,
                        29900L,
                        20000L,
                        30000L,
                        PaymentRefundAccountingService.RefundCoverage.PARTIAL
                );

        when(accountingService.calculate(ATTEMPT_ID))
                .thenReturn(accounting);

        var result = service.getSummary(ORDER_ID);

        assertEquals(ORDER_ID, result.orderId());
        assertEquals(79900L, result.accounting().capturedMinor());
        assertEquals(29900L, result.accounting().succeededMinor());
        assertEquals(30000L, result.accounting().availableMinor());

        verify(accountingService).calculate(ATTEMPT_ID);
    }

    @Test
    void shouldRejectMissingOrder() {

        when(orderRepository.existsById(ORDER_ID))
                .thenReturn(false);

        assertThrows(
                ResourceNotFoundException.class,
                () -> service.getSummary(ORDER_ID)
        );

        verifyNoInteractions(attemptRepository);
        verifyNoInteractions(accountingService);
    }

    @Test
    void shouldRejectOrderWithoutCapturedRazorpayPayment() {

        when(orderRepository.existsById(ORDER_ID))
                .thenReturn(true);

        when(attemptRepository.findByOrder_IdOrderByIdDesc(
                ORDER_ID
        )).thenReturn(List.of());

        assertThrows(
                RefundNotEligibleException.class,
                () -> service.getSummary(ORDER_ID)
        );

        verifyNoInteractions(accountingService);
    }
}
