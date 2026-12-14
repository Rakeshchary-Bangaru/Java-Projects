
package com.ecommerce.service;

import com.ecommerce.exception.ResourceNotFoundException;
import com.ecommerce.model.PaymentRefund;
import com.ecommerce.payment.integration.RefundGatewayResult;
import com.ecommerce.payment.integration.RefundStatus;
import com.ecommerce.repository.SpringDataPaymentRefundRepository;

import com.ecommerce.payment.integration.VerifiedRefundSnapshot;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PaymentRefundResultService {

    private final SpringDataPaymentRefundRepository refundRepository;

    public PaymentRefundResultService(
            SpringDataPaymentRefundRepository refundRepository
    ) {
        this.refundRepository = refundRepository;
    }

    /*
     * Persist a trusted gateway result.
     *
     * The gateway call must happen BEFORE this transaction,
     * never inside it.
     */
    @Transactional
    public RefundResult recordProviderResult(
            String refundId,
            RefundGatewayResult providerResult
    ) {
        if (providerResult == null) {
            throw new IllegalArgumentException(
                    "Provider refund result is required"
            );
        }

        PaymentRefund refund = lockRefund(refundId);

        if (refund.getAmountMinor()
                != providerResult.amountMinor()) {
            throw new IllegalStateException(
                    "Provider refund amount mismatch"
            );
        }

        if (!refund.getCurrency()
                .equals(providerResult.currency())) {
            throw new IllegalStateException(
                    "Provider refund currency mismatch"
            );
        }

        String providerRefundId =
                providerResult.providerRefundId();

        String existingProviderRefundId =
                refund.getProviderRefundId();

        if (existingProviderRefundId != null
                && !existingProviderRefundId.equals(
                providerRefundId
        )) {
            throw new IllegalStateException(
                    "Conflicting provider refund ID"
            );
        }

        RefundStatus current = refund.getStatus();
        RefundStatus incoming = providerResult.status();

        /*
         * Final states cannot be overwritten.
         *
         * Repeated confirmation of the same outcome
         * is idempotent.
         */
        if (current == RefundStatus.SUCCEEDED
                || current == RefundStatus.FAILED) {

            if (incoming == current
                    && providerRefundId.equals(
                    existingProviderRefundId
            )) {
                return toResult(refund, false);
            }

            /*
             * Older PENDING notifications may arrive
             * after a terminal outcome.
             */
            if (incoming == RefundStatus.PENDING
                    && providerRefundId.equals(
                    existingProviderRefundId
            )) {
                return toResult(refund, false);
            }

            throw new IllegalStateException(
                    "Conflicting terminal refund outcome"
            );
        }

        /*
         * Only previously submitted refunds may
         * receive provider outcomes.
         */
        if (current != RefundStatus.SUBMITTING
                && current != RefundStatus.PENDING
                && current != RefundStatus.UNKNOWN) {

            throw new IllegalStateException(
                    "Refund has not been submitted"
            );
        }

        /*
         * Apply the trusted provider result.
         */
        switch (incoming) {

            case PENDING -> refund.markPending(
                    providerRefundId
            );

            case SUCCEEDED -> refund.markSucceeded(
                    providerRefundId
            );

            case FAILED -> {
                /*
                 * First bind the provider refund ID,
                 * then apply definitive failure.
                 *
                 * This uses the existing entity methods
                 * without changing PaymentRefund.
                 */
                refund.markPending(providerRefundId);
                refund.markFailed();
            }

            default -> throw new IllegalArgumentException(
                    "Unsupported provider refund result"
            );
        }

        refundRepository.flush();

        return toResult(refund, true);
    }

    /*
     * Used when the submission outcome is ambiguous:
     * network timeout, connection loss, malformed reply,
     * or an unexpected HTTP response.
     *
     * Do not mark the refund FAILED here.
     */
    @Transactional
    public RefundResult recordUncertainOutcome(
            String refundId
    ) {
        PaymentRefund refund = lockRefund(refundId);

        RefundStatus status = refund.getStatus();

        if (status == RefundStatus.SUBMITTING) {
            refund.markUnknown();
            refundRepository.flush();

            return toResult(refund, true);
        }

        /*
         * A known PENDING refund should remain PENDING.
         * Terminal results must never be downgraded.
         */
        if (status == RefundStatus.UNKNOWN
                || status == RefundStatus.PENDING
                || status == RefundStatus.SUCCEEDED
                || status == RefundStatus.FAILED) {
            return toResult(refund, false);
        }

        throw new IllegalStateException(
                "Cannot record uncertain outcome for " + status
        );
    }


    /*
     * Persist a verified provider snapshot.
     *
     * The Razorpay network request must be completed
     * before this method is invoked.
     *
     * This transaction verifies that the provider
     * payment and refund belong to our records.
     */
    @Transactional
    public RefundResult recordVerifiedSnapshot(
            String refundId,
            VerifiedRefundSnapshot snapshot
    ) {

        if (snapshot == null) {
            throw new IllegalArgumentException(
                    "Verified refund snapshot is required"
            );
        }

        PaymentRefund refund = lockRefund(refundId);

        String storedProviderRefundId =
                refund.getProviderRefundId();

        /*
         * This phase reconciles only refunds with
         * an already recorded provider refund ID.
         */
        if (storedProviderRefundId == null
                || !storedProviderRefundId.equals(
                snapshot.providerRefundId()
        )) {
            throw new IllegalStateException(
                    "Provider refund ID mismatch"
            );
        }

        String storedPaymentId =
                refund.getPaymentAttempt()
                        .getProviderPaymentId();

        if (storedPaymentId == null
                || !storedPaymentId.equals(
                snapshot.providerPaymentId()
        )) {
            throw new IllegalStateException(
                    "Provider payment ID mismatch"
            );
        }

        if (refund.getAmountMinor() != snapshot.amountMinor()) {
            throw new IllegalStateException(
                    "Provider refund amount mismatch"
            );
        }

        if (!refund.getCurrency().equals(snapshot.currency())) {
            throw new IllegalStateException(
                    "Provider refund currency mismatch"
            );
        }

        /*
         * The outer transaction is already active.
         * The existing result-processing method reuses
         * the same transaction and row lock.
         */
        return recordProviderResult(
                refundId,
                snapshot.toGatewayResult()
        );
    }


    private PaymentRefund lockRefund(String refundId) {

        if (refundId == null || refundId.isBlank()) {
            throw new IllegalArgumentException(
                    "Valid refund ID is required"
            );
        }

        return refundRepository
                .findByRefundIdForUpdate(refundId)
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "Refund not found: " + refundId
                        )
                );
    }

    private RefundResult toResult(
            PaymentRefund refund,
            boolean changed
    ) {
        return new RefundResult(
                refund.getRefundId(),
                refund.getProviderRefundId(),
                refund.getAmountMinor(),
                refund.getCurrency(),
                refund.getStatus(),
                changed
        );
    }

    public record RefundResult(
            String refundId,
            String providerRefundId,
            long amountMinor,
            String currency,
            RefundStatus status,
            boolean changed
    ) {}
}
