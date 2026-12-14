
package com.ecommerce.service;

import com.ecommerce.payment.integration.VerifiedPaymentEvent;
import com.ecommerce.payment.integration.WebhookProcessingStatus;
import com.ecommerce.repository.SpringDataPaymentWebhookEventRepository;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import java.util.Objects;

@Service
public class PaymentWebhookCoordinator {

    private final PaymentWebhookProcessingService processingService;
    private final SpringDataPaymentWebhookEventRepository eventRepository;

    public PaymentWebhookCoordinator(
            PaymentWebhookProcessingService processingService,
            SpringDataPaymentWebhookEventRepository eventRepository) {

        this.processingService = processingService;
        this.eventRepository = eventRepository;
    }

    // Deliberately NOT @Transactional.
    // The processing service owns the database transaction.
    public ProcessingResult processCapturedPayment(
            VerifiedPaymentEvent event) {

        Objects.requireNonNull(
                event,
                "Verified payment event is required"
        );

        try {
            processingService.processCapturedPayment(event);
            return ProcessingResult.PROCESSED;

        } catch (DataIntegrityViolationException ex) {

            // The processing transaction has already rolled back.
            // Only a committed PROCESSED record proves a duplicate
            // was handled successfully.
            boolean alreadyProcessed =
                    eventRepository
                            .existsByProviderAndProviderEventIdAndProcessingStatus(
                                    event.provider(),
                                    event.eventId(),
                                    WebhookProcessingStatus.PROCESSED
                            );

            if (alreadyProcessed) {
                return ProcessingResult.ALREADY_PROCESSED;
            }

            // Could be a different database constraint violation,
            // an unresolved event or a temporary database problem.
            // Do not acknowledge it as successfully processed.
            throw ex;
        }
    }

    public enum ProcessingResult {
        PROCESSED,
        ALREADY_PROCESSED
    }


    public ProcessingResult processFailedPayment(
            VerifiedPaymentEvent event) {

        Objects.requireNonNull(
                event,
                "Verified failed payment event is required"
        );

        try {
            processingService.processFailedPayment(event);

            return ProcessingResult.PROCESSED;

        } catch (DataIntegrityViolationException ex) {

            boolean alreadyProcessed =
                    eventRepository
                            .existsByProviderAndProviderEventIdAndProcessingStatus(
                                    event.provider(),
                                    event.eventId(),
                                    WebhookProcessingStatus.PROCESSED
                            );

            if (alreadyProcessed) {
                return ProcessingResult.ALREADY_PROCESSED;
            }

            throw ex;
        }
    }

}
