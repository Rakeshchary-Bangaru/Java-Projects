
package com.ecommerce.service;

import com.ecommerce.payment.integration.RefundStatus;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RootRefundCreationService {

    private final PaymentRefundService refundService;
    private final PaymentRefundCoordinator refundCoordinator;

    public RootRefundCreationService(
            PaymentRefundService refundService,
            PaymentRefundCoordinator refundCoordinator
    ) {
        this.refundService = refundService;
        this.refundCoordinator = refundCoordinator;
    }

    /*
     * No surrounding transaction is allowed.
     *
     * reserveRefund() commits its own transaction.
     * submitRefund() then commits its submission claim
     * before sending the request to Razorpay.
     */
    @Transactional(propagation = Propagation.NEVER)
    public RootRefundCreationResult createRefund(
            long orderId,
            long amountMinor,
            String idempotencyKey
    ) {

        var reservation = refundService.reserveRefund(
                orderId,
                amountMinor,
                idempotencyKey
        );

        /*
         * Always delegate to the coordinator.
         *
         * If the reservation already exists, the
         * coordinator checks whether it can be claimed.
         *
         * A RESERVED refund can be resumed safely.
         * A previously claimed refund is not submitted again.
         */
        var execution = refundCoordinator.submitRefund(
                reservation.refundId()
        );

        return new RootRefundCreationResult(
                reservation.refundId(),
                reservation.orderId(),
                reservation.amountMinor(),
                reservation.currency(),
                execution.status(),
                reservation.newlyReserved(),
                execution.newlySubmitted()
        );
    }

    public record RootRefundCreationResult(
            String refundId,
            long orderId,
            long amountMinor,
            String currency,
            RefundStatus status,
            boolean newlyReserved,
            boolean newlySubmitted
    ) {}
}
