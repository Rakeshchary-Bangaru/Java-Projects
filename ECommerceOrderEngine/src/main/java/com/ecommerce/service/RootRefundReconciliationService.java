
package com.ecommerce.service;

import com.ecommerce.exception.ResourceNotFoundException;
import com.ecommerce.repository.SpringDataPaymentRefundRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RootRefundReconciliationService {

    private final SpringDataPaymentRefundRepository refundRepository;
    private final PaymentRefundReconciliationService reconciliationService;

    public RootRefundReconciliationService(
            SpringDataPaymentRefundRepository refundRepository,
            PaymentRefundReconciliationService reconciliationService
    ) {
        this.refundRepository = refundRepository;
        this.reconciliationService = reconciliationService;
    }

    /*
     * No external Razorpay request may run inside
     * a Spring-managed database transaction.
     */
    @Transactional(propagation = Propagation.NEVER)
    public PaymentRefundResultService.RefundResult reconcile(
            long orderId,
            String refundId
    ) {
        if (orderId <= 0) {
            throw new IllegalArgumentException(
                    "Valid order ID is required"
            );
        }

        if (refundId == null || refundId.isBlank()) {
            throw new IllegalArgumentException(
                    "Valid refund ID is required"
            );
        }

        /*
         * Verify refund ownership before making
         * an external Razorpay API request.
         *
         * The database query performs this check
         * without dereferencing lazy relationships.
         */
        boolean belongsToOrder =
                refundRepository
                        .existsByRefundIdAndPaymentAttempt_Order_Id(
                                refundId,
                                orderId
                        );

        if (!belongsToOrder) {
            throw new ResourceNotFoundException(
                    "Refund not found for the selected order"
            );
        }

        /*
         * Existing service:
         * 1. Fetches the verified Razorpay refund.
         * 2. Validates payment/refund IDs and amount.
         * 3. Updates MySQL within a separate transaction.
         */
        return reconciliationService.reconcileKnownRefund(refundId);
    }
}
