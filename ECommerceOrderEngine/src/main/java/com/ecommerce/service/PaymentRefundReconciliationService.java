
package com.ecommerce.service;

import com.ecommerce.exception.ResourceNotFoundException;
import com.ecommerce.model.PaymentRefund;

import com.ecommerce.payment.integration.VerifiedRefundSnapshot;
import com.ecommerce.payment.integration.razorpay.RazorpayRefundGateway;

import com.ecommerce.repository.SpringDataPaymentRefundRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PaymentRefundReconciliationService {

    private final SpringDataPaymentRefundRepository refundRepository;

    private final RazorpayRefundGateway razorpayGateway;

    private final PaymentRefundResultService resultService;

    public PaymentRefundReconciliationService(
            SpringDataPaymentRefundRepository refundRepository,
            RazorpayRefundGateway razorpayGateway,
            PaymentRefundResultService resultService
    ) {
        this.refundRepository = refundRepository;
        this.razorpayGateway = razorpayGateway;
        this.resultService = resultService;
    }

    /*
     * This method cannot execute inside an existing
     * Spring-managed transaction.
     *
     * The HTTP request happens without holding
     * a MySQL transaction or row lock.
     */
    @Transactional(propagation = Propagation.NEVER)
    public PaymentRefundResultService.RefundResult
    reconcileKnownRefund(String refundId) {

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

        String providerRefundId =
                refund.getProviderRefundId();

        if (providerRefundId == null
                || providerRefundId.isBlank()) {

            throw new IllegalStateException(
                    "Refund has no known provider refund ID; "
                            + "payment-scoped recovery is required"
            );
        }

        /*
         * External provider lookup.
         * No database transaction is active here.
         */
        VerifiedRefundSnapshot snapshot =
                razorpayGateway.getVerifiedRefundStatus(
                        providerRefundId
                );

        /*
         * This is a separate Spring service.
         *
         * Its transactional method reacquires a row
         * lock and checks the current database state
         * before applying the provider snapshot.
         */
        return resultService.recordVerifiedSnapshot(
                refundId,
                snapshot
        );
    }
}
