
package com.ecommerce.service;

import com.ecommerce.model.PaymentAttempt;
import com.ecommerce.model.PaymentRefund;
import com.ecommerce.repository.SpringDataPaymentRefundRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Service
public class RefundRecoveryLocalSnapshotService {

    private final SpringDataPaymentRefundRepository repository;

    public RefundRecoveryLocalSnapshotService(
            SpringDataPaymentRefundRepository repository
    ) {
        this.repository = repository;
    }

    /*
     * Collect local refund references in one
     * read-only database transaction.
     *
     * The expected payment ID must come from a
     * trusted, database-loaded PaymentAttempt,
     * never directly from an HTTP request.
     *
     * No Razorpay network calls occur here.
     */
    @Transactional(readOnly = true)
    public List<RefundRecoveryCorrelationService.LocalRefundReference>
    loadForAttempt(
            long paymentAttemptId,
            String expectedProviderPaymentId
    ) {

        if (paymentAttemptId <= 0) {
            throw new IllegalArgumentException(
                    "Valid payment attempt ID required"
            );
        }

        if (expectedProviderPaymentId == null
                || !expectedProviderPaymentId.matches(
                "pay_[A-Za-z0-9_-]+")) {
            throw new IllegalArgumentException(
                    "Valid provider payment ID required"
            );
        }

        List<PaymentRefund> refunds =
                repository.findByPaymentAttempt_IdOrderByIdAsc(
                        paymentAttemptId
                );

        if (refunds == null) {
            throw new IllegalStateException(
                    "Refund repository returned null"
            );
        }

        List<RefundRecoveryCorrelationService.LocalRefundReference>
                references = new ArrayList<>();

        Set<String> seenRefundIds = new HashSet<>();
        Set<String> seenProviderRefundIds = new HashSet<>();

        for (PaymentRefund refund : refunds) {

            if (refund == null) {
                throw new IllegalStateException(
                        "Null local refund record"
                );
            }

            PaymentAttempt attempt =
                    refund.getPaymentAttempt();

            if (attempt == null
                    || attempt.getId() != paymentAttemptId) {
                throw new IllegalStateException(
                        "Refund belongs to a different attempt"
                );
            }

            if (!expectedProviderPaymentId.equals(
                    attempt.getProviderPaymentId())) {
                throw new IllegalStateException(
                        "Local provider payment ID mismatch"
                );
            }

            String refundId = refund.getRefundId();

            if (refundId == null
                    || refundId.isBlank()
                    || !seenRefundIds.add(refundId)) {
                throw new IllegalStateException(
                        "Missing or duplicate local refund ID"
                );
            }

            String providerRefundId =
                    refund.getProviderRefundId();

            if (providerRefundId != null
                    && providerRefundId.isBlank()) {
                providerRefundId = null;
            }

            if (providerRefundId != null
                    && !seenProviderRefundIds.add(providerRefundId)) {
                throw new IllegalStateException(
                        "Duplicate provider refund ID"
                );
            }

            if (refund.getAmountMinor() <= 0
                    || refund.getCurrency() == null
                    || !refund.getCurrency().matches(
                    "[A-Z]{3}")) {
                throw new IllegalStateException(
                        "Invalid local refund amount or currency"
                );
            }

            references.add(
                    new RefundRecoveryCorrelationService
                            .LocalRefundReference(
                            refundId,
                            providerRefundId,
                            expectedProviderPaymentId,
                            refund.getAmountMinor(),
                            refund.getCurrency()
                    )
            );
        }

        return List.copyOf(references);
    }
}
