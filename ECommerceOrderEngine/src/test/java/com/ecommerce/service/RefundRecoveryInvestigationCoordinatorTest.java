
package com.ecommerce.service;

import com.ecommerce.model.PaymentAttempt;
import com.ecommerce.payment.integration.PaymentProvider;
import com.ecommerce.payment.integration.PaymentStatus;
import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RefundRecoveryInvestigationCoordinatorTest {

    private static final long ATTEMPT_ID = 42L;
    private static final String PAYMENT_ID = "pay_test_123";

    @Mock
    private EntityManager entityManager;

    @Mock
    private RefundRecoveryLocalSnapshotService localSnapshotService;

    @Mock
    private RefundRecoveryAttemptSnapshotService snapshotService;

    @Mock
    private RefundRecoveryInvestigationService investigationService;

    @Test
    void shouldLoadCanonicalAttemptAndLocalRefunds() {

        PaymentAttempt attempt = mock(PaymentAttempt.class);

        when(attempt.getProvider())
                .thenReturn(PaymentProvider.RAZORPAY);

        when(attempt.getStatus())
                .thenReturn(PaymentStatus.CAPTURED);

        when(entityManager.find(
                PaymentAttempt.class, ATTEMPT_ID
        )).thenReturn(attempt);

        when(attempt.getProviderPaymentId())
                .thenReturn(PAYMENT_ID);

        when(localSnapshotService.loadForAttempt(
                ATTEMPT_ID, PAYMENT_ID
        )).thenReturn(List.of());

        var service = new RefundRecoveryAttemptSnapshotService(
                entityManager,
                localSnapshotService
        );

        var snapshot = service.load(ATTEMPT_ID);

        assertEquals(ATTEMPT_ID, snapshot.attemptId());
        assertEquals(PAYMENT_ID, snapshot.providerPaymentId());
        assertTrue(snapshot.localRefunds().isEmpty());
    }

    @Test
    void shouldRejectMissingPaymentAttempt() {

        when(entityManager.find(
                PaymentAttempt.class, ATTEMPT_ID
        )).thenReturn(null);

        var service = new RefundRecoveryAttemptSnapshotService(
                entityManager,
                localSnapshotService
        );

        assertThrows(
                IllegalStateException.class,
                () -> service.load(ATTEMPT_ID)
        );

        verifyNoInteractions(localSnapshotService);
    }

    @Test
    void shouldDelegateCanonicalSnapshotToInvestigation() {

        var snapshot =
                new RefundRecoveryAttemptSnapshotService.AttemptSnapshot(
                        ATTEMPT_ID,
                        PAYMENT_ID,
                        List.of()
                );

        when(snapshotService.load(ATTEMPT_ID))
                .thenReturn(snapshot);

        var expected =
                new RefundRecoveryInvestigationService.InvestigationReport(
                        PAYMENT_ID,
                        0,
                        List.of(),
                        List.of(),
                        List.of()
                );

        when(investigationService.investigate(
                PAYMENT_ID, List.of()
        )).thenReturn(expected);

        var coordinator =
                new RefundRecoveryInvestigationCoordinator(
                        snapshotService,
                        investigationService
                );

        var actual = coordinator.investigateAttempt(ATTEMPT_ID);

        assertSame(expected, actual);

        var inOrder = inOrder(
                snapshotService,
                investigationService
        );

        inOrder.verify(snapshotService).load(ATTEMPT_ID);

        inOrder.verify(investigationService)
                .investigate(PAYMENT_ID, List.of());
    }

    @Test
    void shouldNotCallProviderIfSnapshotLoadingFails() {

        when(snapshotService.load(ATTEMPT_ID))
                .thenThrow(
                        new IllegalStateException(
                                "Invalid payment attempt"
                        )
                );

        var coordinator =
                new RefundRecoveryInvestigationCoordinator(
                        snapshotService,
                        investigationService
                );

        assertThrows(
                IllegalStateException.class,
                () -> coordinator.investigateAttempt(
                        ATTEMPT_ID
                )
        );

        verifyNoInteractions(investigationService);
    }


    @Test
    void shouldRejectNonRazorpayPaymentAttempt() {

        PaymentAttempt attempt = mock(PaymentAttempt.class);

        when(entityManager.find(
                PaymentAttempt.class, ATTEMPT_ID
        )).thenReturn(attempt);

        when(attempt.getProvider())
                .thenReturn(PaymentProvider.STRIPE);

        var service = new RefundRecoveryAttemptSnapshotService(
                entityManager,
                localSnapshotService
        );

        assertThrows(
                IllegalStateException.class,
                () -> service.load(ATTEMPT_ID)
        );

        verifyNoInteractions(localSnapshotService);
    }

    @Test
    void shouldRejectUncapturedPaymentAttempt() {

        PaymentAttempt attempt = mock(PaymentAttempt.class);

        when(entityManager.find(
                PaymentAttempt.class, ATTEMPT_ID
        )).thenReturn(attempt);

        when(attempt.getProvider())
                .thenReturn(PaymentProvider.RAZORPAY);

        when(attempt.getStatus())
                .thenReturn(PaymentStatus.PENDING);

        var service = new RefundRecoveryAttemptSnapshotService(
                entityManager,
                localSnapshotService
        );

        assertThrows(
                IllegalStateException.class,
                () -> service.load(ATTEMPT_ID)
        );

        verifyNoInteractions(localSnapshotService);
    }

    @Test
    void shouldAllowPartiallyRefundedRazorpayAttempt() {

        PaymentAttempt attempt = mock(PaymentAttempt.class);

        when(entityManager.find(
                PaymentAttempt.class, ATTEMPT_ID
        )).thenReturn(attempt);

        when(attempt.getProvider())
                .thenReturn(PaymentProvider.RAZORPAY);

        when(attempt.getStatus())
                .thenReturn(PaymentStatus.PARTIALLY_REFUNDED);

        when(attempt.getProviderPaymentId())
                .thenReturn(PAYMENT_ID);

        when(localSnapshotService.loadForAttempt(
                ATTEMPT_ID, PAYMENT_ID
        )).thenReturn(List.of());

        var service = new RefundRecoveryAttemptSnapshotService(
                entityManager,
                localSnapshotService
        );

        var snapshot = service.load(ATTEMPT_ID);

        assertEquals(PAYMENT_ID, snapshot.providerPaymentId());
        assertTrue(snapshot.localRefunds().isEmpty());
    }

}
