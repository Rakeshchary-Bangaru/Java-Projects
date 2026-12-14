
package com.ecommerce.payment.integration;

public record VerifiedRefundSnapshot(
        String providerRefundId,
        String providerPaymentId,
        RefundStatus status,
        long amountMinor,
        String currency,
        String localRefundId
) {
    // Compatibility with existing tests and callers.
    public VerifiedRefundSnapshot(
            String providerRefundId,
            String providerPaymentId,
            RefundStatus status,
            long amountMinor,
            String currency
    ) {
        this(
                providerRefundId,
                providerPaymentId,
                status,
                amountMinor,
                currency,
                null
        );
    }

    public VerifiedRefundSnapshot {
        if (providerRefundId == null
                || !providerRefundId.matches("rfnd_[A-Za-z0-9_-]+")) {
            throw new IllegalArgumentException(
                    "Invalid provider refund ID"
            );
        }

        if (providerPaymentId == null
                || !providerPaymentId.matches("pay_[A-Za-z0-9_-]+")) {
            throw new IllegalArgumentException(
                    "Invalid provider payment ID"
            );
        }

        if (status != RefundStatus.PENDING
                && status != RefundStatus.SUCCEEDED
                && status != RefundStatus.FAILED) {
            throw new IllegalArgumentException(
                    "Invalid refund status"
            );
        }

        if (amountMinor <= 0) {
            throw new IllegalArgumentException(
                    "Invalid refund amount"
            );
        }

        if (currency == null
                || !currency.matches("[A-Z]{3}")) {
            throw new IllegalArgumentException(
                    "Invalid refund currency"
            );
        }

        if (localRefundId != null
                && (localRefundId.isBlank()
                || localRefundId.length() > 255)) {
            throw new IllegalArgumentException(
                    "Invalid local refund reference"
            );
        }
    }

    public RefundGatewayResult toGatewayResult() {
        return new RefundGatewayResult(
                providerRefundId,
                status,
                amountMinor,
                currency
        );
    }
}
