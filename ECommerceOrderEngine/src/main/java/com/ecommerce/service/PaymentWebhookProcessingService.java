
package com.ecommerce.service;

import com.ecommerce.model.Order;
import com.ecommerce.model.OrderStatus;
import com.ecommerce.model.PaymentAttempt;
import com.ecommerce.model.PaymentWebhookEvent;
import com.ecommerce.payment.integration.PaymentStatus;
import com.ecommerce.payment.integration.VerifiedPaymentEvent;
import com.ecommerce.repository.SpringDataOrderRepository;
import com.ecommerce.repository.SpringDataPaymentAttemptRepository;
import com.ecommerce.repository.SpringDataPaymentWebhookEventRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import jakarta.persistence.EntityManager;

import java.util.Locale;
import java.util.Objects;

@Service
public class PaymentWebhookProcessingService {

    private final SpringDataPaymentAttemptRepository attemptRepository;
    private final SpringDataOrderRepository orderRepository;
    private final SpringDataPaymentWebhookEventRepository eventRepository;
    private final EntityManager entityManager;

    public PaymentWebhookProcessingService(
            SpringDataPaymentAttemptRepository attemptRepository,
            SpringDataOrderRepository orderRepository,
            SpringDataPaymentWebhookEventRepository eventRepository,
            EntityManager entityManager) {

        this.attemptRepository = attemptRepository;
        this.orderRepository = orderRepository;
        this.eventRepository = eventRepository;
        this.entityManager = entityManager;
    }

    @Transactional
    public void processCapturedPayment(VerifiedPaymentEvent event) {

        Objects.requireNonNull(event, "Payment event is required");

        if (event.paymentStatus() != PaymentStatus.CAPTURED) {
            throw new IllegalArgumentException(
                    "Only captured payment events are supported"
            );
        }

        // This event must already have passed a provider-specific
        // cryptographic signature verification.
        // Never call this with client-submitted payment details.

        PaymentAttempt candidate = attemptRepository
                .findByProviderAndProviderOrderId(
                        event.provider(),
                        event.providerOrderId()
                )
                .orElseThrow(() -> new IllegalStateException(
                        "No payment attempt matches provider checkout"
                ));

        long orderId = candidate.getOrder().getId();

        // No modifications have been made in this transaction yet.
// Clear the preliminary unlocked entity before locking.
        entityManager.clear();

        Order order = orderRepository
                .findByIdForUpdate(orderId)
                .orElseThrow(() -> new IllegalStateException(
                        "Payment order not found"
                ));

        PaymentAttempt attempt = attemptRepository
                .findByProviderAndProviderOrderIdForUpdate(
                        event.provider(),
                        event.providerOrderId()
                )
                .orElseThrow(() -> new IllegalStateException(
                        "Payment attempt changed during processing"
                ));

        if (attempt.getOrder().getId() != order.getId()) {
            throw new IllegalStateException(
                    "Payment attempt order mismatch"
            );
        }

        if (attempt.getProvider() != event.provider()
                || !Objects.equals(
                attempt.getProviderOrderId(),
                event.providerOrderId())) {

            throw new IllegalStateException(
                    "Payment provider identity mismatch"
            );
        }

        if (attempt.getAmountMinor() != event.amountMinor()) {
            throw new IllegalStateException(
                    "Captured payment amount mismatch"
            );
        }

        if (!attempt.getCurrency()
                .toUpperCase(Locale.ROOT)
                .equals(event.currency()
                        .toUpperCase(Locale.ROOT))) {

            throw new IllegalStateException(
                    "Captured payment currency mismatch"
            );
        }

        if (attempt.getStatus() == PaymentStatus.CAPTURED) {

            if (!Objects.equals(
                    attempt.getProviderPaymentId(),
                    event.providerPaymentId())) {

                throw new IllegalStateException(
                        "Conflicting captured payment ID"
                );
            }

            if (order.getStatus() != OrderStatus.PAID) {
                throw new IllegalStateException(
                        "Captured payment and order state disagree"
                );
            }

        } else {

            if (attempt.getStatus() != PaymentStatus.PENDING
                    && attempt.getStatus() != PaymentStatus.AUTHORIZED) {

                throw new IllegalStateException(
                        "Payment attempt is not awaiting capture"
                );
            }

            if (order.getStatus() != OrderStatus.PAYMENT_PENDING) {
                throw new IllegalStateException(
                        "Order is not awaiting payment"
                );
            }

            attempt.markCaptured(event.providerPaymentId());
            order.updateStatus(OrderStatus.PAID);
        }

        PaymentWebhookEvent webhookEvent =
                new PaymentWebhookEvent(
                        event.provider(),
                        event.eventId(),
                        event.eventType()
                );

        eventRepository.saveAndFlush(webhookEvent);

        webhookEvent.markProcessed();
    }


    @Transactional
    public void processFailedPayment(VerifiedPaymentEvent event) {

        Objects.requireNonNull(
                event,
                "Failed payment event is required"
        );

        if (event.provider() !=
                com.ecommerce.payment.integration.PaymentProvider.RAZORPAY
                || event.paymentStatus() != PaymentStatus.FAILED
                || !"payment.failed".equals(event.eventType())
                || event.providerPaymentId() == null
                || !event.providerPaymentId().startsWith("pay_")) {

            throw new IllegalArgumentException(
                    "Invalid failed Razorpay payment event"
            );
        }

        PaymentAttempt candidate = attemptRepository
                .findByProviderAndProviderOrderId(
                        event.provider(),
                        event.providerOrderId()
                )
                .orElseThrow(() -> new IllegalStateException(
                        "No checkout matches failed payment"
                ));

        long orderId = candidate.getOrder().getId();

        // Match the lock order used by captured-payment processing.
        entityManager.clear();

        Order order = orderRepository
                .findByIdForUpdate(orderId)
                .orElseThrow(() -> new IllegalStateException(
                        "Payment order not found"
                ));

        PaymentAttempt attempt = attemptRepository
                .findByProviderAndProviderOrderIdForUpdate(
                        event.provider(),
                        event.providerOrderId()
                )
                .orElseThrow(() -> new IllegalStateException(
                        "Payment attempt changed"
                ));

        if (attempt.getOrder().getId() != order.getId()
                || attempt.getProvider() != event.provider()
                || !Objects.equals(
                attempt.getProviderOrderId(),
                event.providerOrderId())) {

            throw new IllegalStateException(
                    "Failed payment identity mismatch"
            );
        }

        if (attempt.getAmountMinor() != event.amountMinor()
                || event.currency() == null
                || !attempt.getCurrency().equalsIgnoreCase(
                event.currency())) {

            throw new IllegalStateException(
                    "Failed payment amount or currency mismatch"
            );
        }

        boolean pending =
                (attempt.getStatus() == PaymentStatus.PENDING
                        || attempt.getStatus() == PaymentStatus.AUTHORIZED)
                        && order.getStatus() == OrderStatus.PAYMENT_PENDING;

        boolean alreadyCaptured =
                attempt.getStatus() == PaymentStatus.CAPTURED
                        && order.getStatus() == OrderStatus.PAID;

        if (!pending && !alreadyCaptured) {
            throw new IllegalStateException(
                    "Order is not in a valid state for failure auditing"
            );
        }

        /*
         * Important:
         *
         * A failed individual Razorpay payment must not
         * change the application's order or attempt status.
         *
         * The customer may retry against the same provider order.
         */

        PaymentWebhookEvent webhookEvent =
                new PaymentWebhookEvent(
                        event.provider(),
                        event.eventId(),
                        event.eventType()
                );

        eventRepository.saveAndFlush(webhookEvent);

        webhookEvent.markProcessed();
    }

}
