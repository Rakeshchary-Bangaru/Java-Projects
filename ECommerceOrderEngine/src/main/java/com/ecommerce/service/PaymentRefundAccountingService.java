
package com.ecommerce.service;

import com.ecommerce.exception.ResourceNotFoundException;
import com.ecommerce.model.PaymentAttempt;
import com.ecommerce.model.PaymentRefund;
import com.ecommerce.payment.integration.PaymentStatus;
import com.ecommerce.payment.integration.RefundStatus;
import com.ecommerce.repository.SpringDataPaymentAttemptRepository;
import com.ecommerce.repository.SpringDataPaymentRefundRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class PaymentRefundAccountingService {

    private final SpringDataPaymentAttemptRepository attemptRepository;
    private final SpringDataPaymentRefundRepository refundRepository;

    public PaymentRefundAccountingService(
            SpringDataPaymentAttemptRepository attemptRepository,
            SpringDataPaymentRefundRepository refundRepository
    ) {
        this.attemptRepository = attemptRepository;
        this.refundRepository = refundRepository;
    }

    public enum RefundCoverage {
        NONE,
        PARTIAL,
        FULL
    }

    @Transactional(readOnly = true)
    public RefundAccountingSummary calculate(long paymentAttemptId) {

        if (paymentAttemptId <= 0) {
            throw new IllegalArgumentException(
                    "Valid payment attempt ID is required"
            );
        }

        PaymentAttempt attempt = attemptRepository
                .findById(paymentAttemptId)
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "Payment attempt not found"
                        )
                );

        PaymentStatus paymentStatus = attempt.getStatus();

        if (paymentStatus != PaymentStatus.CAPTURED
                && paymentStatus != PaymentStatus.PARTIALLY_REFUNDED
                && paymentStatus != PaymentStatus.REFUNDED) {
            throw new IllegalStateException(
                    "Payment has not been captured"
            );
        }

        long capturedMinor = attempt.getAmountMinor();

        List<PaymentRefund> refunds = refundRepository
                .findByPaymentAttempt_IdOrderByIdAsc(
                        paymentAttemptId
                );

        long succeededMinor = 0L;
        long inFlightMinor = 0L;

        for (PaymentRefund refund : refunds) {

            RefundStatus status = refund.getStatus();

            switch (status) {

                case SUCCEEDED -> succeededMinor = Math.addExact(
                        succeededMinor,
                        refund.getAmountMinor()
                );

                case RESERVED, SUBMITTING, PENDING, UNKNOWN ->
                        inFlightMinor = Math.addExact(
                                inFlightMinor,
                                refund.getAmountMinor()
                        );

                case FAILED -> {
                    // Failed refunds release reserved balance.
                }
            }
        }

        long committedMinor = Math.addExact(
                succeededMinor,
                inFlightMinor
        );

        if (committedMinor > capturedMinor) {
            throw new IllegalStateException(
                    "Refund commitments exceed captured amount"
            );
        }

        long availableMinor = capturedMinor - committedMinor;

        RefundCoverage coverage;

        if (succeededMinor == 0L) {
            coverage = RefundCoverage.NONE;
        } else if (succeededMinor == capturedMinor) {
            coverage = RefundCoverage.FULL;
        } else {
            coverage = RefundCoverage.PARTIAL;
        }

        return new RefundAccountingSummary(
                paymentAttemptId,
                attempt.getCurrency(),
                capturedMinor,
                succeededMinor,
                inFlightMinor,
                availableMinor,
                coverage
        );
    }

    public record RefundAccountingSummary(
            long paymentAttemptId,
            String currency,
            long capturedMinor,
            long succeededMinor,
            long inFlightMinor,
            long availableMinor,
            RefundCoverage coverage
    ) {}
}
