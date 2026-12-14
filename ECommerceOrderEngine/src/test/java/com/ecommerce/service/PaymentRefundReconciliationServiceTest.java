
package com.ecommerce.service;

import com.ecommerce.model.PaymentRefund;
import com.ecommerce.payment.integration.RefundStatus;
import com.ecommerce.payment.integration.VerifiedRefundSnapshot;
import com.ecommerce.payment.integration.razorpay.RazorpayRefundGateway;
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
class PaymentRefundReconciliationServiceTest {

    private static final String REFUND_ID =
            "refund-local-123";

    private static final String PROVIDER_REFUND_ID =
            "rfnd_test_456";

    @Mock
    private SpringDataPaymentRefundRepository repository;

    @Mock
    private RazorpayRefundGateway gateway;

    @Mock
    private PaymentRefundResultService resultService;

    @Mock
    private PaymentRefund refund;

    private PaymentRefundReconciliationService service;

    @BeforeEach
    void setUp() {
        service = new PaymentRefundReconciliationService(
                repository,
                gateway,
                resultService
        );
    }

    private void setupKnownRefund() {

        when(repository.findByRefundId(REFUND_ID))
                .thenReturn(Optional.of(refund));

        when(refund.getProviderRefundId())
                .thenReturn(PROVIDER_REFUND_ID);
    }

    private VerifiedRefundSnapshot snapshot() {
        return new VerifiedRefundSnapshot(
                PROVIDER_REFUND_ID,
                "pay_test_123",
                RefundStatus.SUCCEEDED,
                29900L,
                "INR"
        );
    }

    @Test
    void shouldReconcileKnownRefundSuccessfully() {

        setupKnownRefund();

        VerifiedRefundSnapshot snapshot = snapshot();

        when(gateway.getVerifiedRefundStatus(
                PROVIDER_REFUND_ID
        )).thenReturn(snapshot);

        var recorded =
                new PaymentRefundResultService.RefundResult(
                        REFUND_ID,
                        PROVIDER_REFUND_ID,
                        29900L,
                        "INR",
                        RefundStatus.SUCCEEDED,
                        true
                );

        when(resultService.recordVerifiedSnapshot(
                REFUND_ID,
                snapshot
        )).thenReturn(recorded);

        var result = service.reconcileKnownRefund(
                REFUND_ID
        );

        assertEquals(
                RefundStatus.SUCCEEDED,
                result.status()
        );

        assertTrue(result.changed());

        verify(gateway, times(1))
                .getVerifiedRefundStatus(
                        PROVIDER_REFUND_ID
                );

        verify(resultService, times(1))
                .recordVerifiedSnapshot(
                        REFUND_ID,
                        snapshot
                );
    }

    @Test
    void shouldRejectRefundWithoutProviderRefundId() {

        when(repository.findByRefundId(REFUND_ID))
                .thenReturn(Optional.of(refund));

        // A SUBMITTING or UNKNOWN refund may not
        // have a provider refund ID yet.
        when(refund.getProviderRefundId())
                .thenReturn(null);

        assertThrows(
                IllegalStateException.class,
                () -> service.reconcileKnownRefund(
                        REFUND_ID
                )
        );

        verifyNoInteractions(gateway);
        verifyNoInteractions(resultService);
    }

    @Test
    void shouldNotPersistAnythingWhenGatewayLookupFails() {

        setupKnownRefund();

        when(gateway.getVerifiedRefundStatus(
                PROVIDER_REFUND_ID
        )).thenThrow(
                new IllegalStateException(
                        "Simulated Razorpay timeout"
                )
        );

        assertThrows(
                IllegalStateException.class,
                () -> service.reconcileKnownRefund(
                        REFUND_ID
                )
        );

        // The existing DB state must remain untouched.
        verifyNoInteractions(resultService);
    }

    @Test
    void shouldPropagateSnapshotVerificationFailure() {

        setupKnownRefund();

        VerifiedRefundSnapshot snapshot = snapshot();

        when(gateway.getVerifiedRefundStatus(
                PROVIDER_REFUND_ID
        )).thenReturn(snapshot);

        when(resultService.recordVerifiedSnapshot(
                REFUND_ID,
                snapshot
        )).thenThrow(
                new IllegalStateException(
                        "Provider payment ID mismatch"
                )
        );

        assertThrows(
                IllegalStateException.class,
                () -> service.reconcileKnownRefund(
                        REFUND_ID
                )
        );

        // No second submission or fallback write.
        verifyNoMoreInteractions(gateway);
        verify(resultService, times(1))
                .recordVerifiedSnapshot(
                        REFUND_ID,
                        snapshot
                );
    }
}
