
package com.ecommerce.service;

import com.ecommerce.exception.ResourceNotFoundException;
import com.ecommerce.model.PaymentRefund;
import com.ecommerce.payment.integration.RefundStatus;
import com.ecommerce.repository.SpringDataPaymentRefundRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PaymentRefundRecoveryService {

    private final SpringDataPaymentRefundRepository refundRepository;
    private final PaymentRefundReconciliationService reconciliationService;

    public PaymentRefundRecoveryService(
            SpringDataPaymentRefundRepository refundRepository,
            PaymentRefundReconciliationService reconciliationService
    ) {
        this.refundRepository = refundRepository;
        this.reconciliationService = reconciliationService;
    }

    public enum RecoveryDecision {
        RECONCILED,
        ALREADY_FINAL,
        READY_FOR_SUBMISSION,
        NEEDS_INVESTIGATION
    }

    public record RecoveryResult(
            String refundId,
            RefundStatus status,
            RecoveryDecision decision
    ) {}

    /*
     * No database transaction may span the external
     * Razorpay reconciliation call.
     */
    @Transactional(propagation = Propagation.NEVER)
    public RecoveryResult inspectRefund(String refundId) {

        if (refundId == null || refundId.isBlank()) {
            throw new IllegalArgumentException(
                    "Valid refund ID is required"
            );
        }

        PaymentRefund refund = refundRepository
                .findByRefundId(refundId)
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "Refund not found: " + refundId
                        )
                );

        RefundStatus status = refund.getStatus();
        String providerRefundId = refund.getProviderRefundId();

        /*
         * Final outcomes must not be submitted again.
         */
        if (status == RefundStatus.SUCCEEDED
                || status == RefundStatus.FAILED) {

            return new RecoveryResult(
                    refundId,
                    status,
                    RecoveryDecision.ALREADY_FINAL
            );
        }

        /*
         * RESERVED means the provider submission claim
         * has not yet been acquired.
         *
         * A provider ID in RESERVED is inconsistent
         * and must be investigated.
         */
        if (status == RefundStatus.RESERVED) {

            if (providerRefundId != null
                    && !providerRefundId.isBlank()) {

                return new RecoveryResult(
                        refundId,
                        status,
                        RecoveryDecision.NEEDS_INVESTIGATION
                );
            }

            return new RecoveryResult(
                    refundId,
                    status,
                    RecoveryDecision.READY_FOR_SUBMISSION
            );
        }

        /*
         * SUBMITTING, PENDING or UNKNOWN:
         * a known provider refund can be reconciled.
         */
        if (providerRefundId != null
                && !providerRefundId.isBlank()) {

            var reconciled =
                    reconciliationService.reconcileKnownRefund(
                            refundId
                    );

            return new RecoveryResult(
                    refundId,
                    reconciled.status(),
                    RecoveryDecision.RECONCILED
            );
        }

        /*
         * No provider refund ID.
         *
         * Never create a replacement refund merely
         * because the outcome is unknown.
         */
        return new RecoveryResult(
                refundId,
                status,
                RecoveryDecision.NEEDS_INVESTIGATION
        );
    }
}
