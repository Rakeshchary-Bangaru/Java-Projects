
package com.ecommerce.service;

import com.ecommerce.model.PaymentAttempt;
import com.ecommerce.model.PaymentRefund;
import com.ecommerce.model.PaymentWebhookEvent;
import com.ecommerce.payment.integration.PaymentProvider;
import com.ecommerce.payment.integration.RefundStatus;
import com.ecommerce.payment.integration.VerifiedRefundSnapshot;
import com.ecommerce.payment.integration.razorpay.RazorpayRefundWebhookParser;
import com.ecommerce.repository.SpringDataPaymentRefundRepository;
import com.ecommerce.repository.SpringDataPaymentWebhookEventRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RazorpayRefundWebhookProcessingServiceTest {

    private static final String LOCAL_ID = "local-123";
    private static final String PROVIDER_ID = "rfnd_456";
    private static final String PAYMENT_ID = "pay_test_123";

    @Mock
    private SpringDataPaymentRefundRepository refundRepository;

    @Mock
    private SpringDataPaymentWebhookEventRepository eventRepository;

    @Mock
    private PaymentRefundResultService resultService;

    @Mock
    private PaymentRefundRecoveryAssociationService associationService;

    @Mock
    private PaymentRefund refund;

    @Mock
    private PaymentAttempt attempt;

    private RazorpayRefundWebhookProcessingService service;

    @BeforeEach
    void setUp() {
        service = new RazorpayRefundWebhookProcessingService(
                refundRepository,
                eventRepository,
                resultService,
                associationService
        );
    }

    private RazorpayRefundWebhookParser.ParsedRefundEvent event(
            RefundStatus status,
            String localId
    ) {

        String type = status == RefundStatus.SUCCEEDED
                ? "refund.processed"
                : "refund.failed";

        var snapshot = new VerifiedRefundSnapshot(
                PROVIDER_ID,
                PAYMENT_ID,
                status,
                29900L,
                "INR",
                localId
        );

        return new RazorpayRefundWebhookParser.ParsedRefundEvent(
                "evt_test_123",
                type,
                snapshot
        );
    }


    private void setupRefund(String savedProviderId) {

        when(refundRepository.findByRefundIdForUpdate(LOCAL_ID))
                .thenReturn(Optional.of(refund));

        when(refund.getPaymentAttempt())
                .thenReturn(attempt);

        when(attempt.getProvider())
                .thenReturn(PaymentProvider.RAZORPAY);

        when(attempt.getProviderPaymentId())
                .thenReturn(PAYMENT_ID);

        /*
         * These fields are not read when validation
         * fails early due to a payment ID mismatch.
         */
        lenient().when(refund.getAmountMinor())
                .thenReturn(29900L);

        lenient().when(refund.getCurrency())
                .thenReturn("INR");

        lenient().when(refund.getProviderRefundId())
                .thenReturn(savedProviderId);
    }


    @Test
    void shouldProcessSuccessfulRefundWebhook() {

        setupRefund(PROVIDER_ID);

        var event = event(RefundStatus.SUCCEEDED, LOCAL_ID);

        service.processRefundOutcome(event);

        verify(resultService).recordVerifiedSnapshot(
                LOCAL_ID,
                event.snapshot()
        );

        verify(eventRepository).saveAndFlush(
                any(PaymentWebhookEvent.class)
        );

        verify(eventRepository).flush();

        verifyNoInteractions(associationService);
    }

    @Test
    void shouldRecoverUnlinkedRefundUsingExplicitNotes() {

        setupRefund(null);

        var event = event(RefundStatus.SUCCEEDED, LOCAL_ID);

        service.processRefundOutcome(event);

        verify(associationService).associateRecoveredRefund(
                LOCAL_ID,
                event.snapshot()
        );

        verifyNoInteractions(resultService);
        verify(eventRepository).flush();
    }

    @Test
    void shouldRejectMismatchingPaymentId() {

        setupRefund(PROVIDER_ID);

        when(attempt.getProviderPaymentId())
                .thenReturn("pay_different");

        assertThrows(
                IllegalStateException.class,
                () -> service.processRefundOutcome(
                        event(RefundStatus.SUCCEEDED, LOCAL_ID)
                )
        );

        verifyNoInteractions(resultService);
        verifyNoInteractions(associationService);
        verify(eventRepository, never()).flush();
    }

    @Test
    void shouldRejectInvalidEventWithoutWritingDatabase() {

        var snapshot = new VerifiedRefundSnapshot(
                PROVIDER_ID,
                PAYMENT_ID,
                RefundStatus.SUCCEEDED,
                29900L,
                "INR",
                LOCAL_ID
        );

        var invalid =
                new RazorpayRefundWebhookParser.ParsedRefundEvent(
                        "evt_invalid",
                        "refund.failed",
                        snapshot
                );

        assertThrows(
                IllegalArgumentException.class,
                () -> service.processRefundOutcome(invalid)
        );

        verifyNoInteractions(eventRepository);
        verifyNoInteractions(refundRepository);
        verifyNoInteractions(resultService);
        verifyNoInteractions(associationService);
    }
}
