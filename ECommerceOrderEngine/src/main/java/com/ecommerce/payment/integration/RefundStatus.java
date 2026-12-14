
package com.ecommerce.payment.integration;

public enum RefundStatus {

    // Refund amount reserved in our database.
    RESERVED,

    // A worker has claimed the provider API operation.
    SUBMITTING,

    // Razorpay acknowledged the refund, but it is not final.
    PENDING,

    // Provider outcome is uncertain; reconciliation required.
    UNKNOWN,

    // Provider verified the refund as successful.
    SUCCEEDED,

    // Provider definitively confirmed failure.
    FAILED
}
