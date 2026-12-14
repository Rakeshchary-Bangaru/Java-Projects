
package com.ecommerce.service;

import com.ecommerce.model.PaymentRefund;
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
class PaymentRefundRecoveryServiceTest {

    private static final String REFUND_ID =
            "refund-recovery-test";

    @Mock
    private SpringDataPaymentRefundRepository repository;

    @Mock
    private PaymentRefundReconciliationService reconciliationService;

    @Mock
    private PaymentRefund refund;

    private PaymentRefundRecoveryService service;

    @BeforeEach
    void setUp() {
        service = new PaymentRefundRecoveryService(
                repository,
                reconciliationService
        );

        when(repository.findByRefundId(REFUND_ID))
                .thenReturn(Optional.of(refund));
    }

    @Test
    void shouldReconcileKnownPendingRefund() {

        when(refund.getStatus())
                .thenReturn(RefundStatus.PENDING);

        when(refund.getProviderRefundId())
                .thenReturn("rfnd_test_456");

        when(reconciliationService.reconcileKnownRefund(
                REFUND_ID
        )).thenReturn(
                new PaymentRefundResultService.RefundResult(
                        REFUND_ID,
                        "rfnd_test_456",
                        29900L,
                        "INR",
                        RefundStatus.SUCCEEDED,
                        true
                )
        );

        var result = service.inspectRefund(REFUND_ID);

        assertEquals(
                PaymentRefundRecoveryService.RecoveryDecision.RECONCILED,
                result.decision()
        );

        assertEquals(
                RefundStatus.SUCCEEDED,
                result.status()
        );

        verify(reconciliationService).reconcileKnownRefund(
                REFUND_ID
        );
    }

    @Test
    void shouldRequireInvestigationForUnknownWithoutProviderId() {

        when(refund.getStatus())
                .thenReturn(RefundStatus.UNKNOWN);

        var result = service.inspectRefund(REFUND_ID);

        assertEquals(
                PaymentRefundRecoveryService.RecoveryDecision
                        .NEEDS_INVESTIGATION,
                result.decision()
        );

        assertEquals(
                RefundStatus.UNKNOWN,
                result.status()
        );

        verifyNoInteractions(reconciliationService);
    }

    @Test
    void shouldIdentifyUnclaimedReservedRefund() {

        when(refund.getStatus())
                .thenReturn(RefundStatus.RESERVED);

        var result = service.inspectRefund(REFUND_ID);

        assertEquals(
                PaymentRefundRecoveryService.RecoveryDecision
                        .READY_FOR_SUBMISSION,
                result.decision()
        );

        assertEquals(
                RefundStatus.RESERVED,
                result.status()
        );

        verifyNoInteractions(reconciliationService);
    }

    @Test
    void shouldNotReconcileSuccessfulRefundAgain() {

        when(refund.getStatus())
                .thenReturn(RefundStatus.SUCCEEDED);

        var result = service.inspectRefund(REFUND_ID);

        assertEquals(
                PaymentRefundRecoveryService.RecoveryDecision
                        .ALREADY_FINAL,
                result.decision()
        );

        assertEquals(
                RefundStatus.SUCCEEDED,
                result.status()
        );

        verifyNoInteractions(reconciliationService);
    }
}
