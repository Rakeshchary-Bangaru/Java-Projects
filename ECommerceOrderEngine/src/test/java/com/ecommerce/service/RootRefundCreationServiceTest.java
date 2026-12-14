
package com.ecommerce.service;

import com.ecommerce.payment.integration.RefundStatus;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RootRefundCreationServiceTest {

    private static final long ORDER_ID = 123L;
    private static final long AMOUNT_MINOR = 29900L;
    private static final String KEY = "refund-request-123";
    private static final String REFUND_ID = "local-refund-123";

    @Mock
    private PaymentRefundService refundService;

    @Mock
    private PaymentRefundCoordinator refundCoordinator;

    private RootRefundCreationService service;

    @BeforeEach
    void setUp() {
        service = new RootRefundCreationService(
                refundService,
                refundCoordinator
        );
    }

    private PaymentRefundService.RefundReservationResult
    reservation(boolean newlyReserved) {

        return new PaymentRefundService.RefundReservationResult(
                REFUND_ID,
                ORDER_ID,
                "attempt-123",
                AMOUNT_MINOR,
                "INR",
                RefundStatus.RESERVED,
                newlyReserved
        );
    }

    private PaymentRefundCoordinator.RefundExecutionResult
    execution(
            RefundStatus status,
            boolean newlySubmitted
    ) {

        return new PaymentRefundCoordinator.RefundExecutionResult(
                REFUND_ID,
                status,
                newlySubmitted
        );
    }

    @Test
    void shouldReserveAndSubmitNewRefund() {

        when(refundService.reserveRefund(
                ORDER_ID,
                AMOUNT_MINOR,
                KEY
        )).thenReturn(reservation(true));

        when(refundCoordinator.submitRefund(REFUND_ID))
                .thenReturn(execution(RefundStatus.PENDING, true));

        var result = service.createRefund(
                ORDER_ID,
                AMOUNT_MINOR,
                KEY
        );

        assertEquals(REFUND_ID, result.refundId());
        assertEquals(RefundStatus.PENDING, result.status());
        assertTrue(result.newlyReserved());
        assertTrue(result.newlySubmitted());

        var sequence = inOrder(
                refundService,
                refundCoordinator
        );

        sequence.verify(refundService).reserveRefund(
                ORDER_ID,
                AMOUNT_MINOR,
                KEY
        );

        sequence.verify(refundCoordinator).submitRefund(REFUND_ID);
    }

    @Test
    void shouldNotResubmitAlreadyClaimedRefund() {

        when(refundService.reserveRefund(
                ORDER_ID,
                AMOUNT_MINOR,
                KEY
        )).thenReturn(reservation(false));

        when(refundCoordinator.submitRefund(REFUND_ID))
                .thenReturn(execution(RefundStatus.PENDING, false));

        var result = service.createRefund(
                ORDER_ID,
                AMOUNT_MINOR,
                KEY
        );

        assertFalse(result.newlyReserved());
        assertFalse(result.newlySubmitted());
        assertEquals(RefundStatus.PENDING, result.status());

        verify(refundCoordinator, times(1))
                .submitRefund(REFUND_ID);
    }

    @Test
    void shouldPreserveUnknownProviderOutcome() {

        when(refundService.reserveRefund(
                ORDER_ID,
                AMOUNT_MINOR,
                KEY
        )).thenReturn(reservation(false));

        when(refundCoordinator.submitRefund(REFUND_ID))
                .thenReturn(execution(RefundStatus.UNKNOWN, false));

        var result = service.createRefund(
                ORDER_ID,
                AMOUNT_MINOR,
                KEY
        );

        assertEquals(RefundStatus.UNKNOWN, result.status());
        assertFalse(result.newlySubmitted());
    }

    @Test
    void shouldNotSubmitWhenReservationFails() {

        when(refundService.reserveRefund(
                ORDER_ID,
                AMOUNT_MINOR,
                KEY
        )).thenThrow(
                new IllegalStateException(
                        "Refund exceeds remaining refundable amount"
                )
        );

        assertThrows(
                IllegalStateException.class,
                () -> service.createRefund(
                        ORDER_ID,
                        AMOUNT_MINOR,
                        KEY
                )
        );

        verifyNoInteractions(refundCoordinator);
    }
}
