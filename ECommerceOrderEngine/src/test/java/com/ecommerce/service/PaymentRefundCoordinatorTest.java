
package com.ecommerce.service;

import com.ecommerce.payment.integration.*;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.mockito.ArgumentCaptor;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PaymentRefundCoordinatorTest {

    private static final String REFUND_ID = "refund-local-123";

    @Mock
    private PaymentRefundSubmissionService submissionService;

    @Mock
    private RefundGateway gateway;

    @Mock
    private PaymentRefundResultService resultService;

    private PaymentRefundCoordinator coordinator;

    @BeforeEach
    void setUp() {
        coordinator = new PaymentRefundCoordinator(
                submissionService,
                gateway,
                resultService
        );
    }

    private PaymentRefundSubmissionService.RefundSubmissionClaim
    claim(boolean newlyClaimed, RefundStatus status) {

        return new PaymentRefundSubmissionService.RefundSubmissionClaim(
                REFUND_ID,
                "pay_test_123",
                "refund-key-12345",
                29900L,
                "INR",
                status,
                newlyClaimed
        );
    }

    private PaymentRefundResultService.RefundResult
    recorded(RefundStatus status) {

        return new PaymentRefundResultService.RefundResult(
                REFUND_ID,
                "rfnd_test_456",
                29900L,
                "INR",
                status,
                true
        );
    }

    @Test
    void shouldSubmitNewlyClaimedRefund() {

        when(submissionService.claimSubmission(REFUND_ID))
                .thenReturn(claim(
                        true,
                        RefundStatus.SUBMITTING
                ));

        RefundGatewayResult providerResult =
                new RefundGatewayResult(
                        "rfnd_test_456",
                        RefundStatus.PENDING,
                        29900L,
                        "INR"
                );

        when(gateway.submitRefund(any(RefundCommand.class)))
                .thenReturn(providerResult);

        when(resultService.recordProviderResult(
                REFUND_ID,
                providerResult
        )).thenReturn(recorded(RefundStatus.PENDING));

        var result = coordinator.submitRefund(REFUND_ID);

        assertEquals(RefundStatus.PENDING, result.status());
        assertTrue(result.newlySubmitted());

        verify(gateway, times(1))
                .submitRefund(any(RefundCommand.class));

        verify(resultService).recordProviderResult(
                REFUND_ID,
                providerResult
        );
    }

    @Test
    void shouldNotResubmitAlreadyClaimedRefund() {

        when(submissionService.claimSubmission(REFUND_ID))
                .thenReturn(claim(
                        false,
                        RefundStatus.SUBMITTING
                ));

        var result = coordinator.submitRefund(REFUND_ID);

        assertEquals(
                RefundStatus.SUBMITTING,
                result.status()
        );

        assertFalse(result.newlySubmitted());

        verifyNoInteractions(gateway);
        verifyNoInteractions(resultService);
    }

    @Test
    void shouldPreserveBalanceAfterGatewayException() {

        when(submissionService.claimSubmission(REFUND_ID))
                .thenReturn(claim(
                        true,
                        RefundStatus.SUBMITTING
                ));

        when(gateway.submitRefund(any(RefundCommand.class)))
                .thenThrow(
                        new IllegalStateException(
                                "Simulated network timeout"
                        )
                );

        when(resultService.recordUncertainOutcome(REFUND_ID))
                .thenReturn(recorded(RefundStatus.UNKNOWN));

        var result = coordinator.submitRefund(REFUND_ID);

        assertEquals(
                RefundStatus.UNKNOWN,
                result.status()
        );

        verify(resultService).recordUncertainOutcome(
                REFUND_ID
        );

        verify(resultService, never())
                .recordProviderResult(
                        anyString(),
                        any(RefundGatewayResult.class)
                );
    }

    @Test
    void shouldNotMisclassifyPersistenceFailureAsGatewayFailure() {

        when(submissionService.claimSubmission(REFUND_ID))
                .thenReturn(claim(
                        true,
                        RefundStatus.SUBMITTING
                ));

        RefundGatewayResult providerResult =
                new RefundGatewayResult(
                        "rfnd_test_456",
                        RefundStatus.SUCCEEDED,
                        29900L,
                        "INR"
                );

        when(gateway.submitRefund(any(RefundCommand.class)))
                .thenReturn(providerResult);

        when(resultService.recordProviderResult(
                REFUND_ID,
                providerResult
        )).thenThrow(
                new IllegalStateException(
                        "Simulated MySQL persistence failure"
                )
        );

        assertThrows(
                IllegalStateException.class,
                () -> coordinator.submitRefund(REFUND_ID)
        );

        /*
         * The provider may already have refunded money.
         * A persistence error must not cause another
         * request to be submitted.
         */
        verify(gateway, times(1))
                .submitRefund(any(RefundCommand.class));

        verify(resultService, never())
                .recordUncertainOutcome(anyString());
    }



    @Test
    void shouldGenerateStableProviderIdempotencyKey() {

        when(submissionService.claimSubmission(REFUND_ID))
                .thenReturn(claim(
                        true,
                        RefundStatus.SUBMITTING
                ));

        RefundGatewayResult providerResult =
                new RefundGatewayResult(
                        "rfnd_test_456",
                        RefundStatus.PENDING,
                        29900L,
                        "INR"
                );

        when(gateway.submitRefund(any(RefundCommand.class)))
                .thenReturn(providerResult);

        when(resultService.recordProviderResult(
                REFUND_ID,
                providerResult
        )).thenReturn(recorded(RefundStatus.PENDING));

        coordinator.submitRefund(REFUND_ID);

        ArgumentCaptor<RefundCommand> captor =
                ArgumentCaptor.forClass(RefundCommand.class);

        verify(gateway).submitRefund(captor.capture());

        RefundCommand submitted = captor.getValue();

        assertEquals(
                "refund_" + REFUND_ID.replace("-", ""),
                submitted.idempotencyKey()
        );

        assertTrue(
                submitted.idempotencyKey()
                        .matches("[A-Za-z0-9_-]{10,255}")
        );
    }

    @Test
    void shouldRejectSurroundingTransactionsByConfiguration()
            throws Exception {

        var method = PaymentRefundCoordinator.class
                .getMethod("submitRefund", String.class);

        Transactional annotation =
                method.getAnnotation(Transactional.class);

        assertNotNull(annotation);

        assertEquals(
                Propagation.NEVER,
                annotation.propagation()
        );
    }

}
