
package com.ecommerce.service;

import com.ecommerce.payment.integration.RefundStatus;
import com.ecommerce.payment.integration.VerifiedRefundSnapshot;
import com.ecommerce.payment.integration.razorpay.RazorpayRefundGateway;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RefundRecoveryInvestigationServiceTest {

    private static final String PAYMENT_ID = "pay_test_123";

    @Mock
    private RazorpayRefundGateway gateway;

    private RefundRecoveryInvestigationService service;

    @BeforeEach
    void setUp() {
        service = new RefundRecoveryInvestigationService(
                gateway,
                new RefundRecoveryCorrelationService()
        );
    }

    private VerifiedRefundSnapshot snapshot(String refundId) {
        return new VerifiedRefundSnapshot(
                refundId,
                PAYMENT_ID,
                RefundStatus.SUCCEEDED,
                29900L,
                "INR"
        );
    }

    private RefundRecoveryCorrelationService.LocalRefundReference
    local(String refundId, String providerRefundId) {

        return new RefundRecoveryCorrelationService
                .LocalRefundReference(
                refundId,
                providerRefundId,
                PAYMENT_ID,
                29900L,
                "INR"
        );
    }

    @Test
    void shouldFetchAllPagesBeforeProducingReport() {

        List<VerifiedRefundSnapshot> firstPage =
                IntStream.range(0, 50)
                        .mapToObj(i -> snapshot("rfnd_" + i))
                        .toList();

        List<VerifiedRefundSnapshot> secondPage =
                List.of(snapshot("rfnd_50"));

        when(gateway.listVerifiedRefundsForPayment(
                PAYMENT_ID, 50, 0
        )).thenReturn(firstPage);

        when(gateway.listVerifiedRefundsForPayment(
                PAYMENT_ID, 50, 50
        )).thenReturn(secondPage);

        var report = service.investigate(
                PAYMENT_ID,
                List.of(local("local-1", "rfnd_0"))
        );

        assertEquals(51, report.providerRefundCount());
        assertEquals(51, report.matches().size());

        assertEquals(
                RefundRecoveryCorrelationService.MatchDecision
                        .VERIFIED_EXISTING,
                report.matches().get(0).decision()
        );

        assertTrue(report.unlinkedLocalRefundIds().isEmpty());
        assertTrue(report.unobservedProviderRefundIds().isEmpty());

        verify(gateway).listVerifiedRefundsForPayment(
                PAYMENT_ID, 50, 0
        );
        verify(gateway).listVerifiedRefundsForPayment(
                PAYMENT_ID, 50, 50
        );
        verifyNoMoreInteractions(gateway);
    }

    @Test
    void shouldFailInvestigationIfLaterPageFails() {

        List<VerifiedRefundSnapshot> firstPage =
                IntStream.range(0, 50)
                        .mapToObj(i -> snapshot("rfnd_" + i))
                        .toList();

        when(gateway.listVerifiedRefundsForPayment(
                PAYMENT_ID, 50, 0
        )).thenReturn(firstPage);

        when(gateway.listVerifiedRefundsForPayment(
                PAYMENT_ID, 50, 50
        )).thenThrow(
                new IllegalStateException("Provider timeout")
        );

        assertThrows(
                IllegalStateException.class,
                () -> service.investigate(
                        PAYMENT_ID,
                        List.of()
                )
        );
    }

    @Test
    void shouldRejectDuplicateRefundAcrossPages() {

        List<VerifiedRefundSnapshot> firstPage =
                new ArrayList<>(
                        IntStream.range(0, 50)
                                .mapToObj(i -> snapshot("rfnd_" + i))
                                .toList()
                );

        when(gateway.listVerifiedRefundsForPayment(
                PAYMENT_ID, 50, 0
        )).thenReturn(firstPage);

        when(gateway.listVerifiedRefundsForPayment(
                PAYMENT_ID, 50, 50
        )).thenReturn(
                List.of(snapshot("rfnd_0"))
        );

        assertThrows(
                IllegalStateException.class,
                () -> service.investigate(
                        PAYMENT_ID,
                        List.of()
                )
        );
    }

    @Test
    void shouldLeaveUnmatchedRefundsUnlinked() {

        when(gateway.listVerifiedRefundsForPayment(
                PAYMENT_ID, 50, 0
        )).thenReturn(
                List.of(snapshot("rfnd_unknown"))
        );

        var report = service.investigate(
                PAYMENT_ID,
                List.of(
                        local("local-unknown", null),
                        local("local-existing", "rfnd_missing")
                )
        );

        assertEquals(1, report.providerRefundCount());

        assertEquals(
                RefundRecoveryCorrelationService.MatchDecision
                        .UNMATCHED_PROVIDER,
                report.matches().get(0).decision()
        );

        assertNull(
                report.matches().get(0).localRefundId()
        );

        assertEquals(
                List.of("local-unknown"),
                report.unlinkedLocalRefundIds()
        );

        assertEquals(
                List.of("rfnd_missing"),
                report.unobservedProviderRefundIds()
        );
    }
}
