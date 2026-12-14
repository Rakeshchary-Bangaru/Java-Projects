
package com.ecommerce.service;

import com.ecommerce.model.PaymentAttempt;
import com.ecommerce.payment.integration.PaymentProvider;
import com.ecommerce.payment.integration.PaymentStatus;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class RefundRecoveryAttemptSnapshotService {

    private final EntityManager entityManager;
    private final RefundRecoveryLocalSnapshotService localSnapshotService;

    public RefundRecoveryAttemptSnapshotService(
            EntityManager entityManager,
            RefundRecoveryLocalSnapshotService localSnapshotService
    ) {
        this.entityManager = entityManager;
        this.localSnapshotService = localSnapshotService;
    }

    public record AttemptSnapshot(
            long attemptId,
            String providerPaymentId,
            List<RefundRecoveryCorrelationService.LocalRefundReference>
                    localRefunds
    ) {}

    @Transactional(readOnly = true)
    public AttemptSnapshot load(long attemptId) {

        if (attemptId <= 0) {
            throw new IllegalArgumentException(
                    "Valid payment attempt ID required"
            );
        }

        PaymentAttempt attempt =
                entityManager.find(
                        PaymentAttempt.class,
                        attemptId
                );

        if (attempt == null) {
            throw new IllegalStateException(
                    "Payment attempt not found"
            );
        }


        if (attempt.getProvider() != PaymentProvider.RAZORPAY) {
            throw new IllegalStateException(
                    "Refund recovery requires a Razorpay payment attempt"
            );
        }

        PaymentStatus paymentStatus = attempt.getStatus();

        if (paymentStatus != PaymentStatus.CAPTURED
                && paymentStatus != PaymentStatus.PARTIALLY_REFUNDED) {
            throw new IllegalStateException(
                    "Refund recovery requires a captured payment"
            );
        }


        String providerPaymentId =
                attempt.getProviderPaymentId();

        if (providerPaymentId == null
                || !providerPaymentId.matches(
                "pay_[A-Za-z0-9_-]+")) {
            throw new IllegalStateException(
                    "Payment attempt has no valid Razorpay payment ID"
            );
        }

        var localRefunds =
                localSnapshotService.loadForAttempt(
                        attemptId,
                        providerPaymentId
                );

        return new AttemptSnapshot(
                attemptId,
                providerPaymentId,
                List.copyOf(localRefunds)
        );
    }
}
