
package com.ecommerce.service;

import com.ecommerce.payment.integration.RefundCommand;
import com.ecommerce.payment.integration.RefundGateway;
import com.ecommerce.payment.integration.RefundGatewayResult;
import com.ecommerce.payment.integration.RefundStatus;

import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import org.springframework.stereotype.Service;

@Service
public class PaymentRefundCoordinator {

    private final PaymentRefundSubmissionService submissionService;
    private final RefundGateway refundGateway;
    private final PaymentRefundResultService resultService;

    public PaymentRefundCoordinator(
            PaymentRefundSubmissionService submissionService,
            RefundGateway refundGateway,
            PaymentRefundResultService resultService
    ) {
        this.submissionService = submissionService;
        this.refundGateway = refundGateway;
        this.resultService = resultService;
    }

    /*
     * This coordinator deliberately has no @Transactional.
     *
     * The submission claim must commit before any
     * external refund request is sent to Razorpay.
     *
     * Invoke through a nontransactional application
     * boundary. Do not call from an existing transaction.
     */
    @Transactional(propagation = Propagation.NEVER)
    public RefundExecutionResult submitRefund(String refundId) {

        var claim = submissionService.claimSubmission(refundId);

        if (!claim.newlyClaimed()) {
            return new RefundExecutionResult(
                    claim.refundId(),
                    claim.status(),
                    false
            );
        }

        /*
         * The claim is committed before this point,
         * provided the caller has no surrounding transaction.
         */
        RefundCommand command = new RefundCommand(
                claim.refundId(),
                claim.providerPaymentId(),
                providerIdempotencyKey(claim.refundId()),
                claim.amountMinor(),
                claim.currency()
        );

        /*
         * Catch gateway failures only.
         *
         * Do not accidentally treat a database persistence
         * exception as a provider refund failure.
         */
        final RefundGatewayResult providerResult;

        try {
            providerResult = refundGateway.submitRefund(command);

        } catch (Exception gatewayException) {

            /*
             * A timeout, HTTP error, or malformed response
             * does not prove the provider failed to refund.
             *
             * Keep the balance reserved.
             */
            var uncertain = resultService.recordUncertainOutcome(
                    claim.refundId()
            );

            return new RefundExecutionResult(
                    uncertain.refundId(),
                    uncertain.status(),
                    true
            );
        }

        /*
         * Persist outside the gateway try/catch.
         *
         * If persistence fails, propagate the exception;
         * reconciliation must recover the provider outcome.
         */
        var recorded = resultService.recordProviderResult(
                claim.refundId(),
                providerResult
        );

        return new RefundExecutionResult(
                recorded.refundId(),
                recorded.status(),
                true
        );
    }


    private String providerIdempotencyKey(String refundId) {

        if (refundId == null || refundId.isBlank()) {
            throw new IllegalArgumentException(
                    "Valid refund ID is required"
            );
        }

        String providerKey =
                "refund_" + refundId.replace("-", "");

        if (!providerKey.matches("[A-Za-z0-9_-]{10,255}")) {
            throw new IllegalArgumentException(
                    "Invalid provider refund idempotency key"
            );
        }

        return providerKey;
    }


    public record RefundExecutionResult(
            String refundId,
            RefundStatus status,
            boolean newlySubmitted
    ) {}
}
