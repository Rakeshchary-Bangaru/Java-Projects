
package com.ecommerce.service;

import com.ecommerce.model.Order;
import com.ecommerce.model.OrderStatus;
import com.ecommerce.model.PaymentAttempt;
import com.ecommerce.payment.integration.PaymentProvider;
import com.ecommerce.payment.integration.PaymentStatus;
import com.ecommerce.payment.integration.VerifiedPaymentEvent;
import com.ecommerce.repository.SpringDataOrderRepository;
import com.ecommerce.repository.SpringDataPaymentAttemptRepository;

import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Locale;
import java.util.Objects;

@Service
public class VerifiedPaymentReconciliationService {

    private final SpringDataOrderRepository orderRepository;
    private final SpringDataPaymentAttemptRepository attemptRepository;
    private final EntityManager entityManager;

    public VerifiedPaymentReconciliationService(
            SpringDataOrderRepository orderRepository,
            SpringDataPaymentAttemptRepository attemptRepository,
            EntityManager entityManager) {

        this.orderRepository = orderRepository;
        this.attemptRepository = attemptRepository;
        this.entityManager = entityManager;
    }

    @Transactional
    public void applyCapturedPayment(
            long applicationOrderId,
            VerifiedPaymentEvent event) {

        Objects.requireNonNull(event, "Verified payment is required");

        if (event.provider() != PaymentProvider.RAZORPAY
                || event.paymentStatus() != PaymentStatus.CAPTURED
                || applicationOrderId <= 0) {
            throw new IllegalArgumentException(
                    "Invalid Razorpay reconciliation request"
            );
        }

        // Keep the same lock ordering as the webhook processor:
        // application order first, then payment attempt.
        Order order = orderRepository
                .findByIdForUpdate(applicationOrderId)
                .orElseThrow(() -> new IllegalStateException(
                        "Application order not found"
                ));

        PaymentAttempt attempt = attemptRepository
                .findByProviderAndProviderOrderIdForUpdate(
                        PaymentProvider.RAZORPAY,
                        event.providerOrderId()
                )
                .orElseThrow(() -> new IllegalStateException(
                        "Matching Razorpay payment attempt not found"
                ));

        if (attempt.getOrder().getId() != applicationOrderId) {
            throw new IllegalStateException(
                    "Payment belongs to another application order"
            );
        }

        if (!Objects.equals(
                attempt.getProviderOrderId(),
                event.providerOrderId())) {
            throw new IllegalStateException(
                    "Razorpay order ID mismatch"
            );
        }

        if (attempt.getAmountMinor() != event.amountMinor()) {
            throw new IllegalStateException(
                    "Payment amount mismatch"
            );
        }

        if (!attempt.getCurrency()
                .toUpperCase(Locale.ROOT)
                .equals(event.currency().toUpperCase(Locale.ROOT))) {
            throw new IllegalStateException(
                    "Payment currency mismatch"
            );
        }

        // A single Razorpay payment must not be assigned
        // to a different payment attempt.
        attemptRepository
                .findByProviderAndProviderPaymentId(
                        PaymentProvider.RAZORPAY,
                        event.providerPaymentId()
                )
                .ifPresent(existing -> {
                    if (existing.getId() != attempt.getId()) {
                        throw new IllegalStateException(
                                "Payment ID already belongs to another attempt"
                        );
                    }
                });

        if (attempt.getStatus() == PaymentStatus.CAPTURED) {

            if (!Objects.equals(
                    attempt.getProviderPaymentId(),
                    event.providerPaymentId())
                    || order.getStatus() != OrderStatus.PAID) {
                throw new IllegalStateException(
                        "Conflicting captured payment state"
                );
            }

            // Idempotent retry: nothing else to do.
            return;
        }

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

        entityManager.flush();
    }
}
