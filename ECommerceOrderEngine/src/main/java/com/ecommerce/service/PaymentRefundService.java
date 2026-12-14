
package com.ecommerce.service;

import com.ecommerce.exception.ResourceNotFoundException;

import com.ecommerce.model.Order;
import com.ecommerce.model.PaymentAttempt;
import com.ecommerce.model.PaymentRefund;

import com.ecommerce.payment.integration.PaymentProvider;
import com.ecommerce.payment.integration.PaymentStatus;
import com.ecommerce.payment.integration.RefundStatus;

import com.ecommerce.repository.SpringDataOrderRepository;
import com.ecommerce.repository.SpringDataPaymentAttemptRepository;
import com.ecommerce.repository.SpringDataPaymentRefundRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Set;

@Service
public class PaymentRefundService {

    private static final int MAX_IDEMPOTENCY_KEY_LENGTH = 255;

    private static final Set<RefundStatus> RESERVED_STATUSES =
            Set.of(
                    RefundStatus.RESERVED,
                    RefundStatus.SUBMITTING,
                    RefundStatus.PENDING,
                    RefundStatus.UNKNOWN,
                    RefundStatus.SUCCEEDED
            );

    private final SpringDataOrderRepository orderRepository;

    private final SpringDataPaymentAttemptRepository attemptRepository;

    private final SpringDataPaymentRefundRepository refundRepository;

    public PaymentRefundService(
            SpringDataOrderRepository orderRepository,
            SpringDataPaymentAttemptRepository attemptRepository,
            SpringDataPaymentRefundRepository refundRepository
    ) {
        this.orderRepository = orderRepository;
        this.attemptRepository = attemptRepository;
        this.refundRepository = refundRepository;
    }

    @Transactional
    public RefundReservationResult reserveRefund(
            long orderId,
            long amountMinor,
            String idempotencyKey
    ) {

        if (orderId <= 0) {
            throw new IllegalArgumentException(
                    "Valid order ID is required"
            );
        }

        if (amountMinor <= 0) {
            throw new IllegalArgumentException(
                    "Refund amount must be positive"
            );
        }

        if (idempotencyKey == null
                || idempotencyKey.isBlank()
                || idempotencyKey.length()
                > MAX_IDEMPOTENCY_KEY_LENGTH) {

            throw new IllegalArgumentException(
                    "Valid refund idempotency key is required"
            );
        }

        /*
         * All refund reservations for an order must
         * acquire this lock before reading or writing
         * refund records.
         */
        Order order = orderRepository
                .findByIdForUpdate(orderId)
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "Order not found: " + orderId
                        )
                );

        List<PaymentAttempt> attempts =
                attemptRepository.findByOrder_IdOrderByIdDesc(
                        orderId
                );

        /*
         * Phase 1 supports captured Razorpay payments.
         *
         * Later, PARTIALLY_REFUNDED and REFUNDED will
         * be handled through confirmed refund accounting.
         */
        List<PaymentAttempt> capturedAttempts =
                attempts.stream()
                        .filter(attempt ->
                                attempt.getProvider()
                                        == PaymentProvider.RAZORPAY
                        )
                        .filter(attempt ->
                                attempt.getStatus() == PaymentStatus.CAPTURED
                                        || attempt.getStatus() == PaymentStatus.PARTIALLY_REFUNDED
                        )
                        .filter(attempt ->
                                attempt.getProviderPaymentId() != null
                                        && !attempt.getProviderPaymentId()
                                        .isBlank()
                        )
                        .toList();

        if (capturedAttempts.size() != 1) {
            throw new IllegalStateException(
                    "Order must have exactly one captured "
                            + "Razorpay payment for refund reservation"
            );
        }

        PaymentAttempt capturedAttempt =
                capturedAttempts.get(0);

        /*
         * Idempotency check happens under the order lock.
         *
         * A repeated request must use the same order,
         * payment attempt and refund amount.
         */
        var existing =
                refundRepository.findByIdempotencyKey(
                        idempotencyKey
                );

        if (existing.isPresent()) {

            PaymentRefund refund = existing.get();

            if (refund.getPaymentAttempt().getId()
                    != capturedAttempt.getId()
                    || refund.getAmountMinor() != amountMinor) {

                throw new IllegalStateException(
                        "Idempotency key already used "
                                + "for a different refund"
                );
            }

            return toResult(refund, false);
        }

        List<PaymentRefund> refunds =
                refundRepository
                        .findByPaymentAttempt_IdOrderByIdAsc(
                                capturedAttempt.getId()
                        );

        long reservedMinor = 0L;

        for (PaymentRefund refund : refunds) {

            /*
             * A failed refund no longer consumes
             * refundable balance.
             *
             * UNKNOWN is included because a timeout
             * does not prove that a refund failed.
             */
            if (RESERVED_STATUSES.contains(
                    refund.getStatus()
            )) {

                reservedMinor = Math.addExact(
                        reservedMinor,
                        refund.getAmountMinor()
                );
            }
        }

        long capturedMinor =
                capturedAttempt.getAmountMinor();

        if (reservedMinor > capturedMinor) {
            throw new IllegalStateException(
                    "Previously reserved refunds exceed "
                            + "the captured payment amount"
            );
        }

        long availableMinor =
                capturedMinor - reservedMinor;

        if (amountMinor > availableMinor) {
            throw new IllegalStateException(
                    "Refund exceeds remaining refundable amount"
            );
        }

        PaymentRefund refund = new PaymentRefund(
                capturedAttempt,
                amountMinor,
                capturedAttempt.getCurrency(),
                idempotencyKey
        );

        PaymentRefund saved =
                refundRepository.saveAndFlush(refund);

        return toResult(saved, true);
    }

    private RefundReservationResult toResult(
            PaymentRefund refund,
            boolean newlyReserved
    ) {

        return new RefundReservationResult(
                refund.getRefundId(),
                refund.getPaymentAttempt().getOrder().getId(),
                refund.getPaymentAttempt().getAttemptId(),
                refund.getAmountMinor(),
                refund.getCurrency(),
                refund.getStatus(),
                newlyReserved
        );
    }

    public record RefundReservationResult(
            String refundId,
            long orderId,
            String attemptId,
            long amountMinor,
            String currency,
            RefundStatus status,
            boolean newlyReserved
    ) {}
}
