
package com.ecommerce.service;

import com.ecommerce.model.PaymentAttempt;
import com.ecommerce.payment.integration.CheckoutCreationStatus;
import com.ecommerce.payment.integration.PaymentStatus;
import com.ecommerce.repository.SpringDataPaymentAttemptRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;

@Service
public class PaymentReconciliationPersistenceService {

    private final SpringDataPaymentAttemptRepository repository;

    public PaymentReconciliationPersistenceService(
            SpringDataPaymentAttemptRepository repository) {
        this.repository = repository;
    }

    @Transactional
    public void persistVerifiedCheckout(
            PaymentReconciliationSnapshotService.Snapshot snapshot,
            String verifiedProviderOrderId) {

        Objects.requireNonNull(
                snapshot,
                "Payment snapshot is required"
        );

        if (verifiedProviderOrderId == null
                || verifiedProviderOrderId.isBlank()) {

            throw new IllegalArgumentException(
                    "Verified provider checkout ID is required"
            );
        }

        PaymentAttempt attempt = repository
                .findByAttemptIdForUpdate(snapshot.attemptId())
                .orElseThrow(() -> new IllegalArgumentException(
                        "Payment attempt not found"
                ));

        // Prevent a stale reconciliation result from being
        // applied to a different payment attempt or order.
        if (attempt.getOrder().getId() != snapshot.orderId()
                || attempt.getProvider() != snapshot.provider()
                || attempt.getAmountMinor() != snapshot.amountMinor()
                || !Objects.equals(
                attempt.getCurrency(),
                snapshot.currency())) {

            throw new IllegalStateException(
                    "Payment attempt details changed during reconciliation"
            );
        }

        // Another request may have finished persistence
        // while we were contacting the provider.
        if (attempt.getCheckoutCreationStatus()
                == CheckoutCreationStatus.COMPLETED) {

            if (verifiedProviderOrderId.equals(
                    attempt.getProviderOrderId())) {
                return;
            }

            throw new IllegalStateException(
                    "Conflicting completed checkout"
            );
        }

        if (attempt.getStatus() != PaymentStatus.CREATED) {
            throw new IllegalStateException(
                    "Payment status changed during reconciliation"
            );
        }

        CheckoutCreationStatus state =
                attempt.getCheckoutCreationStatus();

        if (state != CheckoutCreationStatus.UNKNOWN
                && state != CheckoutCreationStatus.IN_PROGRESS) {

            throw new IllegalStateException(
                    "Checkout is not awaiting reconciliation"
            );
        }

        if (attempt.getProviderOrderId() != null
                && !attempt.getProviderOrderId()
                .equals(verifiedProviderOrderId)) {

            throw new IllegalStateException(
                    "Conflicting provider checkout ID"
            );
        }

        attempt.completeCheckoutCreation(
                verifiedProviderOrderId
        );
    }
}
