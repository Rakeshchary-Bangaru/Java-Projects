
package com.ecommerce.service;

import com.ecommerce.exception.ResourceNotFoundException;
import com.ecommerce.payment.integration.RefundStatus;
import com.ecommerce.repository.SpringDataPaymentRefundRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RootRefundReconciliationServiceTest {

    private static final long ORDER_ID = 1795665537548L;

    private static final String REFUND_ID =
            "f3f8c0e9-f626-47a8-afb1-087a54a63034";

    @Mock
    private SpringDataPaymentRefundRepository refundRepository;

    @Mock
    private PaymentRefundReconciliationService reconciliationService;

    @InjectMocks
    private RootRefundReconciliationService service;

    private PaymentRefundResultService.RefundResult successResult;

    @BeforeEach
    void setUp() {
        successResult = new PaymentRefundResultService.RefundResult(
                REFUND_ID,
                "rfnd_U9PopYsaMQ6bjk",
                100L,
                "INR",
                RefundStatus.SUCCEEDED,
                true
        );
    }

    @Test
    void shouldReconcileRefundBelongingToOrder() {
        when(refundRepository
                .existsByRefundIdAndPaymentAttempt_Order_Id(
                        REFUND_ID, ORDER_ID
                ))
                .thenReturn(true);

        when(reconciliationService.reconcileKnownRefund(REFUND_ID))
                .thenReturn(successResult);

        var result = service.reconcile(ORDER_ID, REFUND_ID);

        assertEquals(RefundStatus.SUCCEEDED, result.status());
        assertEquals(100L, result.amountMinor());

        verify(reconciliationService)
                .reconcileKnownRefund(REFUND_ID);
    }

    @Test
    void shouldRejectRefundBelongingToDifferentOrder() {
        when(refundRepository
                .existsByRefundIdAndPaymentAttempt_Order_Id(
                        REFUND_ID, ORDER_ID
                ))
                .thenReturn(false);

        assertThrows(
                ResourceNotFoundException.class,
                () -> service.reconcile(ORDER_ID, REFUND_ID)
        );

        verifyNoInteractions(reconciliationService);
    }

    @Test
    void shouldRejectInvalidOrderId() {
        assertThrows(
                IllegalArgumentException.class,
                () -> service.reconcile(0L, REFUND_ID)
        );

        verifyNoInteractions(refundRepository, reconciliationService);
    }

    @Test
    void shouldRejectBlankRefundId() {
        assertThrows(
                IllegalArgumentException.class,
                () -> service.reconcile(ORDER_ID, " ")
        );

        verifyNoInteractions(refundRepository, reconciliationService);
    }

    @Test
    void shouldPropagateProviderFailureWithoutCreatingRefund() {
        when(refundRepository
                .existsByRefundIdAndPaymentAttempt_Order_Id(
                        REFUND_ID, ORDER_ID
                ))
                .thenReturn(true);

        when(reconciliationService.reconcileKnownRefund(REFUND_ID))
                .thenThrow(new IllegalStateException(
                        "Razorpay refund transport failure"
                ));

        assertThrows(
                IllegalStateException.class,
                () -> service.reconcile(ORDER_ID, REFUND_ID)
        );

        verify(reconciliationService, times(1))
                .reconcileKnownRefund(REFUND_ID);
    }
}
