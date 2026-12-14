
package com.ecommerce.service;

import com.ecommerce.payment.integration.RefundStatus;
import com.ecommerce.payment.integration.VerifiedRefundSnapshot;
import com.ecommerce.payment.integration.razorpay.RazorpayRefundGateway;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PaymentRefundRecoveryCoordinatorTest {

    private static final String LOCAL_ID = "local-123";
    private static final String PROVIDER_ID = "rfnd_456";

    @Mock
    private RazorpayRefundGateway gateway;

    @Mock
    private PaymentRefundRecoveryAssociationService
            associationService;

    private PaymentRefundRecoveryCoordinator coordinator;

    @BeforeEach
    void setUp() {
        coordinator = new PaymentRefundRecoveryCoordinator(
                gateway,
                associationService
        );
    }

    private VerifiedRefundSnapshot snapshot(
            String localRefundId
    ) {
        return new VerifiedRefundSnapshot(
                PROVIDER_ID,
                "pay_test_123",
                RefundStatus.SUCCEEDED,
                29900L,
                "INR",
                localRefundId
        );
    }

    @Test
    void shouldRecoverUsingFreshProviderSnapshot() {

        var verified = snapshot(LOCAL_ID);

        var persisted =
                new PaymentRefundResultService.RefundResult(
                        LOCAL_ID,
                        PROVIDER_ID,
                        29900L,
                        "INR",
                        RefundStatus.SUCCEEDED,
                        true
                );

        when(gateway.getVerifiedRefundStatus(PROVIDER_ID))
                .thenReturn(verified);

        when(associationService.associateRecoveredRefund(
                LOCAL_ID, verified
        )).thenReturn(persisted);

        var result = coordinator.recoverExistingRefund(
                LOCAL_ID,
                PROVIDER_ID
        );

        assertEquals(RefundStatus.SUCCEEDED, result.status());

        var inOrder = inOrder(gateway, associationService);

        inOrder.verify(gateway)
                .getVerifiedRefundStatus(PROVIDER_ID);

        inOrder.verify(associationService)
                .associateRecoveredRefund(
                        LOCAL_ID,
                        verified
                );
    }

    @Test
    void shouldRejectMismatchingLocalRefundReference() {

        when(gateway.getVerifiedRefundStatus(PROVIDER_ID))
                .thenReturn(snapshot("local-other"));

        assertThrows(
                IllegalStateException.class,
                () -> coordinator.recoverExistingRefund(
                        LOCAL_ID,
                        PROVIDER_ID
                )
        );

        verifyNoInteractions(associationService);
    }

    @Test
    void shouldNotAssociateWhenRazorpayLookupFails() {

        when(gateway.getVerifiedRefundStatus(PROVIDER_ID))
                .thenThrow(
                        new IllegalStateException(
                                "Razorpay lookup unavailable"
                        )
                );

        assertThrows(
                IllegalStateException.class,
                () -> coordinator.recoverExistingRefund(
                        LOCAL_ID,
                        PROVIDER_ID
                )
        );

        verifyNoInteractions(associationService);
    }

    @Test
    void shouldRejectInvalidIdsBeforeProviderLookup() {

        assertThrows(
                IllegalArgumentException.class,
                () -> coordinator.recoverExistingRefund(
                        "",
                        PROVIDER_ID
                )
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> coordinator.recoverExistingRefund(
                        LOCAL_ID,
                        "invalid-provider-id"
                )
        );

        verifyNoInteractions(gateway);
        verifyNoInteractions(associationService);
    }
}
