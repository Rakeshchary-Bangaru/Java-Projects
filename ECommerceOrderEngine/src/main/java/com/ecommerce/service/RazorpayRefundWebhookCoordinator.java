
package com.ecommerce.service;

import com.ecommerce.model.PaymentWebhookEvent;
import com.ecommerce.payment.integration.PaymentProvider;
import com.ecommerce.payment.integration.WebhookProcessingStatus;
import com.ecommerce.payment.integration.razorpay.RazorpayRefundWebhookParser;
import com.ecommerce.repository.SpringDataPaymentWebhookEventRepository;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import java.util.Objects;

@Service
public class RazorpayRefundWebhookCoordinator {

    private final RazorpayRefundWebhookProcessingService processingService;
    private final SpringDataPaymentWebhookEventRepository eventRepository;

    public RazorpayRefundWebhookCoordinator(
            RazorpayRefundWebhookProcessingService processingService,
            SpringDataPaymentWebhookEventRepository eventRepository
    ) {
        this.processingService = processingService;
        this.eventRepository = eventRepository;
    }

    public enum ProcessingResult {
        PROCESSED,
        ALREADY_PROCESSED
    }

    /*
     * Intentionally not @Transactional.
     *
     * The processing service owns the transaction.
     * On a constraint violation that transaction must
     * finish rolling back before we inspect event history.
     */
    public ProcessingResult processRefundOutcome(
            RazorpayRefundWebhookParser.ParsedRefundEvent event
    ) {

        Objects.requireNonNull(
                event,
                "Refund webhook event is required"
        );

        try {
            processingService.processRefundOutcome(event);

            return ProcessingResult.PROCESSED;

        } catch (DataIntegrityViolationException ex) {

            /*
             * The provider/event ID pair may already exist.
             *
             * Do not assume every database constraint
             * violation represents a duplicate webhook.
             */
            PaymentWebhookEvent existing = eventRepository
                    .findByProviderAndProviderEventId(
                            PaymentProvider.RAZORPAY,
                            event.eventId()
                    )
                    .orElseThrow(() -> ex);

            boolean sameEventType =
                    event.eventType().equals(
                            existing.getEventType()
                    );

            boolean alreadyProcessed =
                    existing.getProcessingStatus()
                            == WebhookProcessingStatus.PROCESSED;

            if (sameEventType && alreadyProcessed) {
                return ProcessingResult.ALREADY_PROCESSED;
            }

            /*
             * An event ID with conflicting type or
             * incomplete processing must not be
             * acknowledged as a successful duplicate.
             */
            throw ex;
        }
    }
}
