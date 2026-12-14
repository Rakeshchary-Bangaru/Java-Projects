
package com.ecommerce.payment.integration;

public record RefundGatewayResult(
        String providerRefundId,
        RefundStatus status,
        long amountMinor,
        String currency
) {
    public RefundGatewayResult {

        if (providerRefundId == null ||
                providerRefundId.isBlank()) {
            throw new IllegalArgumentException(
                    "Provider refund ID is required"
            );
        }

        if (status != RefundStatus.PENDING &&
                status != RefundStatus.SUCCEEDED &&
                status != RefundStatus.FAILED) {
            throw new IllegalArgumentException(
                    "Invalid provider refund result status"
            );
        }

        if (amountMinor <= 0) {
            throw new IllegalArgumentException(
                    "Invalid provider refund amount"
            );
        }

        if (currency == null ||
                !currency.matches("[A-Z]{3}")) {
            throw new IllegalArgumentException(
                    "Invalid provider refund currency"
            );
        }
    }
}
