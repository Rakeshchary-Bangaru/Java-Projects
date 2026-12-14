
package com.ecommerce.service;

import com.ecommerce.model.PaymentAttempt;
import com.ecommerce.payment.integration.CheckoutCreationStatus;
import com.ecommerce.payment.integration.PaymentProvider;
import com.ecommerce.payment.integration.PaymentStatus;
import com.ecommerce.repository.SpringDataPaymentAttemptRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PaymentReconciliationSnapshotService {

    private final SpringDataPaymentAttemptRepository repository;

    public PaymentReconciliationSnapshotService(
            SpringDataPaymentAttemptRepository repository) {
        this.repository = repository;
    }

    @Transactional(readOnly = true)
    public Snapshot load(String attemptId) {

        if (attemptId == null || attemptId.isBlank()) {
            throw new IllegalArgumentException(
                    "Payment attempt ID is required"
            );
        }

        PaymentAttempt attempt = repository
                .findByAttemptId(attemptId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "Payment attempt not found"
                ));

        CheckoutCreationStatus state =
                attempt.getCheckoutCreationStatus();

        if (attempt.getStatus() != PaymentStatus.CREATED
                || (state != CheckoutCreationStatus.UNKNOWN
                && state != CheckoutCreationStatus.IN_PROGRESS)) {

            throw new IllegalStateException(
                    "Payment attempt does not require checkout recovery"
            );
        }

        return new Snapshot(
                attempt.getAttemptId(),
                attempt.getOrder().getId(),
                attempt.getProvider(),
                attempt.getProviderOrderId(),
                attempt.getAmountMinor(),
                attempt.getCurrency()
        );
    }

    public record Snapshot(
            String attemptId,
            long orderId,
            PaymentProvider provider,
            String providerOrderId,
            long amountMinor,
            String currency
    ) {}
}
