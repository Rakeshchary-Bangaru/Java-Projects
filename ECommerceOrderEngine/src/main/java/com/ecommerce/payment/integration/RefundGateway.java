
package com.ecommerce.payment.integration;

public interface RefundGateway {

    PaymentProvider provider();

    /*
     * This is an external network operation.
     *
     * Call it only after the submission claim
     * has been committed to the database.
     */
    RefundGatewayResult submitRefund(
            RefundCommand command
    );

    /*
     * Fetch a known refund from the provider.
     *
     * Used for webhook-independent reconciliation.
     */
    RefundGatewayResult getRefundStatus(
            String providerRefundId
    );
}
