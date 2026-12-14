
package com.ecommerce.service;

import com.ecommerce.exception.ResourceNotFoundException;
import com.ecommerce.model.PaymentAttempt;
import com.ecommerce.model.PaymentRefund;

import com.ecommerce.payment.integration.PaymentProvider;
import com.ecommerce.payment.integration.PaymentStatus;
import com.ecommerce.payment.integration.RefundStatus;

import com.ecommerce.repository.SpringDataPaymentRefundRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PaymentRefundSubmissionService {

    private final SpringDataPaymentRefundRepository refundRepository;

    public PaymentRefundSubmissionService(
            SpringDataPaymentRefundRepository refundRepository
    ) {
        this.refundRepository = refundRepository;
    }

    /*
     * Claims a refund for external gateway submission.
     *
     * This method performs DATABASE WORK ONLY.
     *
     * Never call Razorpay inside this transaction.
     */
    @Transactional
    public RefundSubmissionClaim claimSubmission(
            String refundId
    ) {

        if (refundId == null || refundId.isBlank()) {
            throw new IllegalArgumentException(
                    "Valid refund ID is required"
            );
        }

        /*
         * Serialize competing claims for this refund.
         */
        PaymentRefund refund = refundRepository
                .findByRefundIdForUpdate(refundId)
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "Refund not found: " + refundId
                        )
                );

        PaymentAttempt attempt = refund.getPaymentAttempt();

        if (attempt.getProvider() != PaymentProvider.RAZORPAY) {
            throw new IllegalStateException(
                    "Only Razorpay refunds are supported"
            );
        }

        if (attempt.getStatus() != PaymentStatus.CAPTURED
                && attempt.getStatus()
                != PaymentStatus.PARTIALLY_REFUNDED) {

            throw new IllegalStateException(
                    "Payment is not eligible for refund submission"
            );
        }

        String providerPaymentId =
                attempt.getProviderPaymentId();

        if (providerPaymentId == null
                || providerPaymentId.isBlank()) {

            throw new IllegalStateException(
                    "Captured Razorpay payment ID is missing"
            );
        }

        /*
         * Entity state machine ensures only RESERVED
         * refunds can be claimed.
         *
         * A second worker sees SUBMITTING and receives
         * newlyClaimed=false.
         */
        boolean newlyClaimed = refund.claimSubmission();

        /*
         * The locked managed entity will be flushed at
         * transaction commit.
         *
         * The caller must wait for this method to return
         * successfully before attempting any gateway call.
         */
        refundRepository.flush();

        return new RefundSubmissionClaim(
                refund.getRefundId(),
                providerPaymentId,
                refund.getIdempotencyKey(),
                refund.getAmountMinor(),
                refund.getCurrency(),
                refund.getStatus(),
                newlyClaimed
        );
    }

    public record RefundSubmissionClaim(
            String refundId,
            String providerPaymentId,
            String idempotencyKey,
            long amountMinor,
            String currency,
            RefundStatus status,
            boolean newlyClaimed
    ) {}
}
