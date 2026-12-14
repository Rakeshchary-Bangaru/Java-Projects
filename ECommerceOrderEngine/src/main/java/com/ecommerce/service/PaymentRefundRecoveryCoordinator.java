
package com.ecommerce.service;

import com.ecommerce.payment.integration.VerifiedRefundSnapshot;
import com.ecommerce.payment.integration.razorpay.RazorpayRefundGateway;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PaymentRefundRecoveryCoordinator {

    private final RazorpayRefundGateway gateway;

    private final PaymentRefundRecoveryAssociationService
            associationService;

    public PaymentRefundRecoveryCoordinator(
            RazorpayRefundGateway gateway,
            PaymentRefundRecoveryAssociationService associationService
    ) {
        this.gateway = gateway;
        this.associationService = associationService;
    }

    /*
     * Recover an existing provider refund.
     *
     * This method must not run inside an open
     * database transaction because it calls Razorpay.
     *
     * It never submits a new refund.
     */
    @Transactional(propagation = Propagation.NEVER)
    public PaymentRefundResultService.RefundResult
    recoverExistingRefund(
            String localRefundId,
            String providerRefundId
    ) {

        if (localRefundId == null
                || localRefundId.isBlank()) {
            throw new IllegalArgumentException(
                    "Valid local refund ID is required"
            );
        }

        if (providerRefundId == null
                || !providerRefundId.matches(
                "rfnd_[A-Za-z0-9_-]+")) {
            throw new IllegalArgumentException(
                    "Valid provider refund ID is required"
            );
        }

        /*
         * Fetch current information from Razorpay.
         *
         * No MySQL transaction or row lock
         * is held during this network operation.
         */
        VerifiedRefundSnapshot snapshot =
                gateway.getVerifiedRefundStatus(
                        providerRefundId
                );

        if (snapshot == null) {
            throw new IllegalStateException(
                    "Razorpay returned no refund snapshot"
            );
        }

        if (!providerRefundId.equals(
                snapshot.providerRefundId())) {
            throw new IllegalStateException(
                    "Razorpay refund identity mismatch"
            );
        }

        /*
         * Require explicit request-level identity.
         * Never recover using only matching amounts.
         */
        if (!localRefundId.equals(
                snapshot.localRefundId())) {
            throw new IllegalStateException(
                    "Provider refund notes do not identify "
                            + "the requested local refund"
            );
        }

        /*
         * The association service starts a separate
         * transaction and rechecks the canonical
         * MySQL records under a pessimistic lock.
         */
        return associationService.associateRecoveredRefund(
                localRefundId,
                snapshot
        );
    }
}
