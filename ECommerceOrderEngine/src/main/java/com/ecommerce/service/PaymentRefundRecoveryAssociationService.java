
package com.ecommerce.service;

import com.ecommerce.model.PaymentAttempt;
import com.ecommerce.model.PaymentRefund;
import com.ecommerce.payment.integration.PaymentProvider;
import com.ecommerce.payment.integration.RefundStatus;
import com.ecommerce.payment.integration.VerifiedRefundSnapshot;
import com.ecommerce.repository.SpringDataPaymentRefundRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PaymentRefundRecoveryAssociationService {

    private final SpringDataPaymentRefundRepository repository;
    private final PaymentRefundResultService resultService;

    public PaymentRefundRecoveryAssociationService(
            SpringDataPaymentRefundRepository repository,
            PaymentRefundResultService resultService
    ) {
        this.repository = repository;
        this.resultService = resultService;
    }

    /*
     * Associate an existing Razorpay refund with
     * its original local refund.
     *
     * The provider snapshot must have been obtained
     * through the trusted Razorpay gateway.
     *
     * No HTTP calls occur in this transaction.
     */
    @Transactional
    public PaymentRefundResultService.RefundResult
    associateRecoveredRefund(
            String refundId,
            VerifiedRefundSnapshot snapshot
    ) {

        if (refundId == null || refundId.isBlank()) {
            throw new IllegalArgumentException(
                    "Valid local refund ID is required"
            );
        }

        if (snapshot == null) {
            throw new IllegalArgumentException(
                    "Verified provider snapshot is required"
            );
        }

        /*
         * An explicit provider-side reference is required.
         * Never recover using the amount alone.
         */
        if (!refundId.equals(snapshot.localRefundId())) {
            throw new IllegalStateException(
                    "Provider refund reference does not match local refund"
            );
        }

        PaymentRefund refund = repository
                .findByRefundIdForUpdate(refundId)
                .orElseThrow(() ->
                        new IllegalStateException(
                                "Local refund not found"
                        )
                );

        PaymentAttempt attempt = refund.getPaymentAttempt();

        if (attempt == null
                || attempt.getProvider() != PaymentProvider.RAZORPAY) {
            throw new IllegalStateException(
                    "Refund does not belong to a Razorpay attempt"
            );
        }

        if (!snapshot.providerPaymentId().equals(
                attempt.getProviderPaymentId())) {
            throw new IllegalStateException(
                    "Recovered refund payment ID mismatch"
            );
        }

        if (refund.getAmountMinor() != snapshot.amountMinor()) {
            throw new IllegalStateException(
                    "Recovered refund amount mismatch"
            );
        }

        if (!snapshot.currency().equals(refund.getCurrency())) {
            throw new IllegalStateException(
                    "Recovered refund currency mismatch"
            );
        }

        String existingProviderId = refund.getProviderRefundId();

        if (existingProviderId != null
                && !existingProviderId.equals(
                snapshot.providerRefundId())) {
            throw new IllegalStateException(
                    "Local refund already linked to another provider refund"
            );
        }

        /*
         * Check for an existing association to
         * a different local refund.
         *
         * A unique database constraint is also
         * needed for cross-transaction protection.
         */
        repository.findByProviderRefundId(
                snapshot.providerRefundId()
        ).ifPresent(other -> {

            if (!refundId.equals(other.getRefundId())) {
                throw new IllegalStateException(
                        "Provider refund ID belongs to another local refund"
                );
            }
        });

        if (existingProviderId == null) {

            RefundStatus status = refund.getStatus();

            if (status != RefundStatus.SUBMITTING
                    && status != RefundStatus.UNKNOWN
                    && status != RefundStatus.PENDING) {
                throw new IllegalStateException(
                        "Refund status is not eligible for recovery"
                );
            }

            /*
             * Attach the verified provider ID.
             * All changes remain in this transaction.
             */
            refund.markPending(snapshot.providerRefundId());
        }

        /*
         * Reuse the existing result state machine.
         * Both methods participate in the same transaction.
         */
        return resultService.recordVerifiedSnapshot(
                refundId,
                snapshot
        );
    }
}
