
package com.ecommerce.service;

import com.ecommerce.model.PaymentAttempt;
import com.ecommerce.model.PaymentRefund;
import com.ecommerce.repository.SpringDataPaymentRefundRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RefundRecoveryLocalSnapshotServiceTest {

    private static final long ATTEMPT_ID = 42L;
    private static final String PAYMENT_ID = "pay_test_123";

    @Mock
    private SpringDataPaymentRefundRepository repository;

    private RefundRecoveryLocalSnapshotService service;

    @BeforeEach
    void setUp() {
        service = new RefundRecoveryLocalSnapshotService(
                repository
        );
    }


    private PaymentRefund refund(
            String localId,
            String providerRefundId,
            String providerPaymentId
    ) {

        PaymentAttempt attempt = mock(PaymentAttempt.class);

        lenient().when(attempt.getId())
                .thenReturn(ATTEMPT_ID);

        lenient().when(attempt.getProviderPaymentId())
                .thenReturn(providerPaymentId);

        PaymentRefund refund = mock(PaymentRefund.class);

        lenient().when(refund.getPaymentAttempt())
                .thenReturn(attempt);

        lenient().when(refund.getRefundId())
                .thenReturn(localId);

        lenient().when(refund.getProviderRefundId())
                .thenReturn(providerRefundId);

        lenient().when(refund.getAmountMinor())
                .thenReturn(29900L);

        lenient().when(refund.getCurrency())
                .thenReturn("INR");

        return refund;
    }


    @Test
    void shouldLoadLocalRefundReferences() {

        var first = refund(
                "local-1",
                "rfnd_first",
                PAYMENT_ID
        );

        var second = refund(
                "local-2",
                null,
                PAYMENT_ID
        );

        when(repository.findByPaymentAttempt_IdOrderByIdAsc(
                ATTEMPT_ID
        )).thenReturn(List.of(first, second));

        var references = service.loadForAttempt(
                ATTEMPT_ID,
                PAYMENT_ID
        );

        assertEquals(2, references.size());

        assertEquals(
                "rfnd_first",
                references.get(0).providerRefundId()
        );

        assertNull(
                references.get(1).providerRefundId()
        );

        assertEquals(
                PAYMENT_ID,
                references.get(1).providerPaymentId()
        );

        assertThrows(
                UnsupportedOperationException.class,
                () -> references.clear()
        );
    }

    @Test
    void shouldReturnEmptySnapshotWhenNoRefundsExist() {

        when(repository.findByPaymentAttempt_IdOrderByIdAsc(
                ATTEMPT_ID
        )).thenReturn(List.of());

        var references = service.loadForAttempt(
                ATTEMPT_ID,
                PAYMENT_ID
        );

        assertTrue(references.isEmpty());
    }

    @Test
    void shouldRejectRefundBelongingToDifferentPayment() {

        var invalid = refund(
                "local-1",
                "rfnd_first",
                "pay_different"
        );

        when(repository.findByPaymentAttempt_IdOrderByIdAsc(
                ATTEMPT_ID
        )).thenReturn(List.of(invalid));

        assertThrows(
                IllegalStateException.class,
                () -> service.loadForAttempt(
                        ATTEMPT_ID,
                        PAYMENT_ID
                )
        );
    }

    @Test
    void shouldRejectDuplicateLocalRefundIds() {

        var first = refund(
                "local-duplicate",
                "rfnd_first",
                PAYMENT_ID
        );

        var second = refund(
                "local-duplicate",
                "rfnd_second",
                PAYMENT_ID
        );

        when(repository.findByPaymentAttempt_IdOrderByIdAsc(
                ATTEMPT_ID
        )).thenReturn(List.of(first, second));

        assertThrows(
                IllegalStateException.class,
                () -> service.loadForAttempt(
                        ATTEMPT_ID,
                        PAYMENT_ID
                )
        );
    }
}
