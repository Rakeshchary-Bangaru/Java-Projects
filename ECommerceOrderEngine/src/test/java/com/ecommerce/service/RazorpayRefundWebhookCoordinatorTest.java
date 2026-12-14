
package com.ecommerce.service;

import com.ecommerce.model.PaymentWebhookEvent;
import com.ecommerce.payment.integration.PaymentProvider;
import com.ecommerce.payment.integration.RefundStatus;
import com.ecommerce.payment.integration.VerifiedRefundSnapshot;
import com.ecommerce.payment.integration.razorpay.RazorpayRefundWebhookParser;
import com.ecommerce.repository.SpringDataPaymentWebhookEventRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RazorpayRefundWebhookCoordinatorTest {

    private static final String EVENT_ID =
            "evt_refund_123";

    @Mock
    private RazorpayRefundWebhookProcessingService processingService;

    @Mock
    private SpringDataPaymentWebhookEventRepository eventRepository;

    private RazorpayRefundWebhookCoordinator coordinator;

    @BeforeEach
    void setUp() {
        coordinator = new RazorpayRefundWebhookCoordinator(
                processingService,
                eventRepository
        );
    }

    private RazorpayRefundWebhookParser.ParsedRefundEvent event() {

        var snapshot = new VerifiedRefundSnapshot(
                "rfnd_456",
                "pay_test_123",
                RefundStatus.SUCCEEDED,
                29900L,
                "INR",
                "local-123"
        );

        return new RazorpayRefundWebhookParser.ParsedRefundEvent(
                EVENT_ID,
                "refund.processed",
                snapshot
        );
    }

    private PaymentWebhookEvent processedEvent(
            String eventType
    ) {

        PaymentWebhookEvent event =
                new PaymentWebhookEvent(
                        PaymentProvider.RAZORPAY,
                        EVENT_ID,
                        eventType
                );

        event.markProcessed();

        return event;
    }

    @Test
    void shouldProcessNewRefundEvent() {

        var event = event();

        var result = coordinator.processRefundOutcome(event);

        assertEquals(
                RazorpayRefundWebhookCoordinator.ProcessingResult.PROCESSED,
                result
        );

        verify(processingService).processRefundOutcome(event);
        verifyNoInteractions(eventRepository);
    }

    @Test
    void shouldAcknowledgeAlreadyProcessedDuplicate() {

        var event = event();

        doThrow(new DataIntegrityViolationException(
                "Duplicate webhook event"
        )).when(processingService).processRefundOutcome(event);

        when(eventRepository.findByProviderAndProviderEventId(
                PaymentProvider.RAZORPAY,
                EVENT_ID
        )).thenReturn(
                Optional.of(processedEvent("refund.processed"))
        );

        var result = coordinator.processRefundOutcome(event);

        assertEquals(
                RazorpayRefundWebhookCoordinator.ProcessingResult
                        .ALREADY_PROCESSED,
                result
        );
    }

    @Test
    void shouldRejectDuplicateEventIdWithDifferentType() {

        var event = event();

        doThrow(new DataIntegrityViolationException(
                "Duplicate webhook event"
        )).when(processingService).processRefundOutcome(event);

        when(eventRepository.findByProviderAndProviderEventId(
                PaymentProvider.RAZORPAY,
                EVENT_ID
        )).thenReturn(
                Optional.of(processedEvent("refund.failed"))
        );

        assertThrows(
                DataIntegrityViolationException.class,
                () -> coordinator.processRefundOutcome(event)
        );
    }

    @Test
    void shouldNotAcknowledgeUnrelatedDatabaseViolation() {

        var event = event();

        doThrow(new DataIntegrityViolationException(
                "Unrelated database constraint violation"
        )).when(processingService).processRefundOutcome(event);

        when(eventRepository.findByProviderAndProviderEventId(
                PaymentProvider.RAZORPAY,
                EVENT_ID
        )).thenReturn(Optional.empty());

        assertThrows(
                DataIntegrityViolationException.class,
                () -> coordinator.processRefundOutcome(event)
        );
    }
}
