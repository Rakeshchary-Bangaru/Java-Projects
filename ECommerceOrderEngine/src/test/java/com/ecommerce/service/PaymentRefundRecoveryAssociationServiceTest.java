
package com.ecommerce.service;

import com.ecommerce.model.PaymentAttempt;
import com.ecommerce.model.PaymentRefund;
import com.ecommerce.payment.integration.PaymentProvider;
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
class PaymentRefundRecoveryAssociationServiceTest {

    private static final String REFUND_ID = "local-123";
    private static final String PAYMENT_ID = "pay_test_123";
    private static final String PROVIDER_REFUND_ID = "rfnd_456";

    @Mock
    private SpringDataPaymentRefundRepository repository;

    @Mock
    private PaymentRefundResultService resultService;

    @Mock
    private PaymentRefund refund;

    @Mock
    private PaymentAttempt attempt;

    private PaymentRefundRecoveryAssociationService service;

    @BeforeEach
    void setUp() {
        service = new PaymentRefundRecoveryAssociationService(
                repository,
                resultService
        );
    }

    private VerifiedRefundSnapshot snapshot(String localId) {
        return new VerifiedRefundSnapshot(
                PROVIDER_REFUND_ID,
                PAYMENT_ID,
                RefundStatus.SUCCEEDED,
                29900L,
                "INR",
                localId
        );
    }

    private void setupEligibleRefund() {

        when(repository.findByRefundIdForUpdate(REFUND_ID))
                .thenReturn(Optional.of(refund));

        when(refund.getPaymentAttempt()).thenReturn(attempt);

        when(attempt.getProvider())
                .thenReturn(PaymentProvider.RAZORPAY);

        when(attempt.getProviderPaymentId())
                .thenReturn(PAYMENT_ID);

        when(refund.getAmountMinor()).thenReturn(29900L);
        when(refund.getCurrency()).thenReturn("INR");
    }

    @Test
    void shouldAssociateVerifiedRecoveredRefund() {

        setupEligibleRefund();

        when(refund.getStatus())
                .thenReturn(RefundStatus.UNKNOWN);

        var snapshot = snapshot(REFUND_ID);

        var expected =
                new PaymentRefundResultService.RefundResult(
                        REFUND_ID,
                        PROVIDER_REFUND_ID,
                        29900L,
                        "INR",
                        RefundStatus.SUCCEEDED,
                        true
                );

        when(resultService.recordVerifiedSnapshot(
                REFUND_ID, snapshot
        )).thenReturn(expected);

        var result = service.associateRecoveredRefund(
                REFUND_ID,
                snapshot
        );

        verify(refund).markPending(PROVIDER_REFUND_ID);

        verify(resultService).recordVerifiedSnapshot(
                REFUND_ID,
                snapshot
        );

        assertEquals(RefundStatus.SUCCEEDED, result.status());
    }

    @Test
    void shouldRejectMissingExplicitLocalReference() {

        var snapshot = snapshot(null);

        assertThrows(
                IllegalStateException.class,
                () -> service.associateRecoveredRefund(
                        REFUND_ID,
                        snapshot
                )
        );

        verifyNoInteractions(repository);
        verifyNoInteractions(resultService);
    }

    @Test
    void shouldRejectConflictingProviderRefundId() {

        setupEligibleRefund();

        when(refund.getProviderRefundId())
                .thenReturn("rfnd_original");

        var snapshot = snapshot(REFUND_ID);

        assertThrows(
                IllegalStateException.class,
                () -> service.associateRecoveredRefund(
                        REFUND_ID,
                        snapshot
                )
        );

        verifyNoInteractions(resultService);
        verify(refund, never()).markPending(anyString());
    }

    @Test
    void shouldRejectProviderRefundLinkedToDifferentLocalRefund() {

        setupEligibleRefund();

        PaymentRefund otherRefund = mock(PaymentRefund.class);

        when(otherRefund.getRefundId())
                .thenReturn("local-other");

        when(repository.findByProviderRefundId(
                PROVIDER_REFUND_ID
        )).thenReturn(Optional.of(otherRefund));

        var snapshot = snapshot(REFUND_ID);

        assertThrows(
                IllegalStateException.class,
                () -> service.associateRecoveredRefund(
                        REFUND_ID,
                        snapshot
                )
        );

        verifyNoInteractions(resultService);
        verify(refund, never()).markPending(anyString());
    }
}
