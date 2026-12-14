
package com.ecommerce.service;

import com.ecommerce.payment.integration.PaymentProvider;
import com.ecommerce.payment.integration.PaymentStatus;
import com.ecommerce.payment.integration.VerifiedPaymentEvent;
import com.ecommerce.payment.integration.WebhookProcessingStatus;
import com.ecommerce.repository.SpringDataPaymentWebhookEventRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.dao.DataIntegrityViolationException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PaymentWebhookCoordinatorTest {

    @Mock
    private PaymentWebhookProcessingService processingService;

    @Mock
    private SpringDataPaymentWebhookEventRepository eventRepository;

    private PaymentWebhookCoordinator coordinator;

    private VerifiedPaymentEvent event;


    private VerifiedPaymentEvent failedWebhookEvent() {

        return new VerifiedPaymentEvent(
                PaymentProvider.RAZORPAY,
                "evt_failed_001",
                "payment.failed",
                "order_test_123",
                "pay_failed_123",
                200000L,
                "INR",
                PaymentStatus.FAILED
        );
    }


    @BeforeEach
    void setUp() {

        coordinator = new PaymentWebhookCoordinator(
                processingService,
                eventRepository
        );

        event = new VerifiedPaymentEvent(
                PaymentProvider.RAZORPAY,
                "evt_test_001",
                "payment.captured",
                "order_test_123",
                "pay_test_123",
                200000L,
                "INR",
                PaymentStatus.CAPTURED
        );
    }

    @Test
    void shouldProcessNewWebhookSuccessfully() {

        var result = coordinator.processCapturedPayment(event);

        assertEquals(
                PaymentWebhookCoordinator.ProcessingResult.PROCESSED,
                result
        );

        verify(processingService).processCapturedPayment(event);
        verifyNoInteractions(eventRepository);
    }

    @Test
    void shouldAcknowledgeCommittedDuplicate() {

        doThrow(new DataIntegrityViolationException(
                "Duplicate event"
        )).when(processingService)
                .processCapturedPayment(event);

        when(eventRepository
                .existsByProviderAndProviderEventIdAndProcessingStatus(
                        PaymentProvider.RAZORPAY,
                        "evt_test_001",
                        WebhookProcessingStatus.PROCESSED
                )).thenReturn(true);

        var result = coordinator.processCapturedPayment(event);

        assertEquals(
                PaymentWebhookCoordinator.ProcessingResult.ALREADY_PROCESSED,
                result
        );

        verify(processingService, times(1))
                .processCapturedPayment(event);
    }

    @Test
    void shouldNotAcknowledgeUnprocessedEvent() {

        DataIntegrityViolationException failure =
                new DataIntegrityViolationException(
                        "Database constraint violation"
                );

        doThrow(failure).when(processingService)
                .processCapturedPayment(event);

        when(eventRepository
                .existsByProviderAndProviderEventIdAndProcessingStatus(
                        PaymentProvider.RAZORPAY,
                        "evt_test_001",
                        WebhookProcessingStatus.PROCESSED
                )).thenReturn(false);

        DataIntegrityViolationException thrown =
                assertThrows(
                        DataIntegrityViolationException.class,
                        () -> coordinator.processCapturedPayment(event)
                );

        assertSame(failure, thrown);
    }

    @Test
    void shouldPropagateOtherProcessingFailures() {

        IllegalStateException failure =
                new IllegalStateException(
                        "Payment amount mismatch"
                );

        doThrow(failure).when(processingService)
                .processCapturedPayment(event);

        IllegalStateException thrown =
                assertThrows(
                        IllegalStateException.class,
                        () -> coordinator.processCapturedPayment(event)
                );

        assertSame(failure, thrown);
        verifyNoInteractions(eventRepository);
    }


    @Test
    void shouldProcessNewFailedWebhookSuccessfully() {

        VerifiedPaymentEvent failedEvent = failedWebhookEvent();

        var result = coordinator.processFailedPayment(failedEvent);

        assertEquals(
                PaymentWebhookCoordinator.ProcessingResult.PROCESSED,
                result
        );

        verify(processingService).processFailedPayment(failedEvent);

        verifyNoInteractions(eventRepository);
    }

    @Test
    void shouldAcknowledgeDuplicateProcessedFailedWebhook() {

        VerifiedPaymentEvent failedEvent = failedWebhookEvent();

        doThrow(new DataIntegrityViolationException(
                "Duplicate failed payment event"
        )).when(processingService).processFailedPayment(failedEvent);

        when(eventRepository
                .existsByProviderAndProviderEventIdAndProcessingStatus(
                        PaymentProvider.RAZORPAY,
                        "evt_failed_001",
                        WebhookProcessingStatus.PROCESSED
                )).thenReturn(true);

        var result = coordinator.processFailedPayment(failedEvent);

        assertEquals(
                PaymentWebhookCoordinator.ProcessingResult.ALREADY_PROCESSED,
                result
        );

        verify(processingService, times(1))
                .processFailedPayment(failedEvent);

        verify(eventRepository)
                .existsByProviderAndProviderEventIdAndProcessingStatus(
                        PaymentProvider.RAZORPAY,
                        "evt_failed_001",
                        WebhookProcessingStatus.PROCESSED
                );
    }

    @Test
    void shouldNotAcknowledgeUnprocessedFailedWebhook() {

        VerifiedPaymentEvent failedEvent = failedWebhookEvent();

        DataIntegrityViolationException failure =
                new DataIntegrityViolationException(
                        "Failed payment event database error"
                );

        doThrow(failure)
                .when(processingService)
                .processFailedPayment(failedEvent);

        when(eventRepository
                .existsByProviderAndProviderEventIdAndProcessingStatus(
                        PaymentProvider.RAZORPAY,
                        "evt_failed_001",
                        WebhookProcessingStatus.PROCESSED
                )).thenReturn(false);

        DataIntegrityViolationException thrown = assertThrows(
                DataIntegrityViolationException.class,
                () -> coordinator.processFailedPayment(failedEvent)
        );

        assertSame(failure, thrown);
    }

}
