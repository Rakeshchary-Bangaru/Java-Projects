
package com.ecommerce.service;

import com.ecommerce.exception.ResourceNotFoundException;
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

import com.ecommerce.exception.RefundNotEligibleException;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

@Service
public class RootRefundHistoryService {

    private final SpringDataOrderRepository orderRepository;
    private final SpringDataPaymentAttemptRepository attemptRepository;
    private final SpringDataPaymentRefundRepository refundRepository;

    public RootRefundHistoryService(
            SpringDataOrderRepository orderRepository,
            SpringDataPaymentAttemptRepository attemptRepository,
            SpringDataPaymentRefundRepository refundRepository
    ) {
        this.orderRepository = orderRepository;
        this.attemptRepository = attemptRepository;
        this.refundRepository = refundRepository;
    }

    @Transactional(readOnly = true)
    public List<RefundHistoryItem> getHistory(long orderId) {

        if (orderId <= 0) {
            throw new IllegalArgumentException(
                    "Valid order ID is required"
            );
        }

        if (!orderRepository.existsById(orderId)) {
            throw new ResourceNotFoundException(
                    "Order not found: " + orderId
            );
        }

        List<PaymentAttempt> eligibleAttempts =
                attemptRepository
                        .findByOrder_IdOrderByIdDesc(orderId)
                        .stream()
                        .filter(attempt ->
                                attempt.getProvider()
                                        == PaymentProvider.RAZORPAY
                        )
                        .filter(attempt ->
                                attempt.getStatus() == PaymentStatus.CAPTURED
                                        || attempt.getStatus()
                                        == PaymentStatus.PARTIALLY_REFUNDED
                                        || attempt.getStatus()
                                        == PaymentStatus.REFUNDED
                        )
                        .filter(attempt ->
                                attempt.getProviderPaymentId() != null
                                        && !attempt.getProviderPaymentId().isBlank()
                        )
                        .toList();

        if (eligibleAttempts.size() != 1) {
            throw new RefundNotEligibleException(
                    "Order must have exactly one captured Razorpay payment"
            );
        }

        long paymentAttemptId = eligibleAttempts.get(0).getId();

        return refundRepository
                .findByPaymentAttempt_IdOrderByIdAsc(paymentAttemptId)
                .stream()
                .map(this::toHistoryItem)
                .toList();
    }

    private RefundHistoryItem toHistoryItem(PaymentRefund refund) {

        return new RefundHistoryItem(
                refund.getRefundId(),
                refund.getProviderRefundId(),
                refund.getAmountMinor(),
                refund.getCurrency(),
                refund.getStatus(),
                refund.getCreatedAt().atOffset(ZoneOffset.UTC),
                refund.getUpdatedAt().atOffset(ZoneOffset.UTC)
        );
    }

    public record RefundHistoryItem(
            String refundId,
            String providerRefundId,
            long amountMinor,
            String currency,
            RefundStatus status,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt
    ) {}
}
