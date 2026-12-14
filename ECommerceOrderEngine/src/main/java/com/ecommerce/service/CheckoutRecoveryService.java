package com.ecommerce.service;

import com.ecommerce.model.Order;
import com.ecommerce.model.PaymentAttempt;
import com.ecommerce.repository.SpringDataOrderRepository;
import com.ecommerce.repository.SpringDataPaymentAttemptRepository;

import jakarta.persistence.EntityManager;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CheckoutRecoveryService {

    private final SpringDataPaymentAttemptRepository attemptRepository;
    private final SpringDataOrderRepository orderRepository;
    private final EntityManager entityManager;

    public CheckoutRecoveryService(
            SpringDataPaymentAttemptRepository attemptRepository,
            SpringDataOrderRepository orderRepository,
            EntityManager entityManager) {

        this.attemptRepository = attemptRepository;
        this.orderRepository = orderRepository;
        this.entityManager = entityManager;
    }

    @Transactional
    public void markUnknown(String attemptId) {
        PaymentAttempt attempt = lockAttemptWithOrder(attemptId);
        attempt.markCheckoutCreationUnknown();
    }

    @Transactional
    public void markDefiniteFailure(String attemptId) {
        PaymentAttempt attempt = lockAttemptWithOrder(attemptId);
        attempt.markCheckoutCreationFailed();
    }

    private PaymentAttempt lockAttemptWithOrder(String attemptId) {

        if (attemptId == null || attemptId.isBlank()) {
            throw new IllegalArgumentException(
                    "Payment attempt ID is required"
            );
        }

        PaymentAttempt candidate = attemptRepository
                .findByAttemptId(attemptId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "Payment attempt not found"
                ));

        long orderId = candidate.getOrder().getId();

        entityManager.clear();

        Order order = orderRepository
                .findByIdForUpdate(orderId)
                .orElseThrow(() -> new IllegalStateException(
                        "Payment order not found"
                ));

        PaymentAttempt attempt = attemptRepository
                .findByAttemptIdForUpdate(attemptId)
                .orElseThrow(() -> new IllegalStateException(
                        "Payment attempt changed during recovery"
                ));

        if (attempt.getOrder().getId() != order.getId()) {
            throw new IllegalStateException(
                    "Payment attempt order mismatch"
            );
        }

        return attempt;
    }
}