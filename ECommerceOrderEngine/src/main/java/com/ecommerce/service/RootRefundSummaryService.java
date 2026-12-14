
package com.ecommerce.service;

import com.ecommerce.exception.ResourceNotFoundException;
import com.ecommerce.model.PaymentAttempt;
import com.ecommerce.payment.integration.PaymentProvider;
import com.ecommerce.payment.integration.PaymentStatus;
import com.ecommerce.repository.SpringDataOrderRepository;
import com.ecommerce.repository.SpringDataPaymentAttemptRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ecommerce.exception.RefundNotEligibleException;

import java.util.List;

@Service
public class RootRefundSummaryService {

    private final SpringDataOrderRepository orderRepository;
    private final SpringDataPaymentAttemptRepository attemptRepository;
    private final PaymentRefundAccountingService accountingService;

    public RootRefundSummaryService(
            SpringDataOrderRepository orderRepository,
            SpringDataPaymentAttemptRepository attemptRepository,
            PaymentRefundAccountingService accountingService
    ) {
        this.orderRepository = orderRepository;
        this.attemptRepository = attemptRepository;
        this.accountingService = accountingService;
    }

    @Transactional(readOnly = true)
    public RootRefundSummary getSummary(long orderId) {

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

        PaymentAttempt attempt = eligibleAttempts.get(0);

        var summary = accountingService.calculate(
                attempt.getId()
        );

        return new RootRefundSummary(
                orderId,
                summary
        );
    }

    public record RootRefundSummary(
            long orderId,
            PaymentRefundAccountingService.RefundAccountingSummary accounting
    ) {}
}
