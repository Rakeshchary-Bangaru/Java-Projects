
package com.ecommerce.payment.integration;

public record RefundCommand(
        String refundId,
        String providerPaymentId,
        String idempotencyKey,
        long amountMinor,
        String currency
) {
    public RefundCommand {

        if (refundId == null || refundId.isBlank()) {
            throw new IllegalArgumentException(
                    "Refund ID is required"
            );
        }

        if (providerPaymentId == null ||
                !providerPaymentId.startsWith("pay_")) {
            throw new IllegalArgumentException(
                    "Valid Razorpay payment ID is required"
            );
        }

        if (idempotencyKey == null ||
                !idempotencyKey.matches("[A-Za-z0-9_-]{10,255}")) {
            throw new IllegalArgumentException(
                    "Invalid Razorpay refund idempotency key"
            );
        }

        if (amountMinor <= 0) {
            throw new IllegalArgumentException(
                    "Refund amount must be positive"
            );
        }

        if (!"INR".equals(currency)) {
            throw new IllegalArgumentException(
                    "Only INR refunds are currently supported"
            );
        }
    }
}
