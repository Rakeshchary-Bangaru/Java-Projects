
package com.ecommerce.model;

import com.ecommerce.payment.integration.RefundStatus;

import jakarta.persistence.*;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Locale;
import java.util.UUID;

@Entity
@Table(
        name = "payment_refunds",
        uniqueConstraints = {
                @UniqueConstraint(
                        name = "uk_payment_refunds_refund_id",
                        columnNames = "refund_id"
                ),
                @UniqueConstraint(
                        name = "uk_payment_refunds_idempotency",
                        columnNames = "idempotency_key"
                ),
                @UniqueConstraint(
                        name = "uk_payment_refunds_provider_refund",
                        columnNames = "provider_refund_id"
                )
        }
)
public class PaymentRefund {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(
            name = "refund_id",
            nullable = false,
            length = 36
    )
    private String refundId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(
            name = "payment_attempt_id",
            nullable = false
    )
    private PaymentAttempt paymentAttempt;

    @Column(
            name = "idempotency_key",
            nullable = false,
            length = 255
    )
    private String idempotencyKey;

    @Column(name = "amount_minor", nullable = false)
    private long amountMinor;

    @Column(name = "currency", nullable = false, length = 3)
    private String currency;

    @Column(name = "provider_refund_id", length = 255)
    private String providerRefundId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 30)
    private RefundStatus status;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    protected PaymentRefund() {
        // JPA
    }

    public PaymentRefund(
            PaymentAttempt paymentAttempt,
            long amountMinor,
            String currency,
            String idempotencyKey
    ) {

        if (paymentAttempt == null) {
            throw new IllegalArgumentException(
                    "Payment attempt is required"
            );
        }

        if (amountMinor <= 0) {
            throw new IllegalArgumentException(
                    "Refund amount must be positive"
            );
        }

        if (amountMinor > paymentAttempt.getAmountMinor()) {
            throw new IllegalArgumentException(
                    "Refund exceeds captured payment amount"
            );
        }

        if (currency == null ||
                !currency.matches("[A-Za-z]{3}")) {
            throw new IllegalArgumentException(
                    "Valid refund currency is required"
            );
        }

        String normalizedCurrency =
                currency.toUpperCase(Locale.ROOT);

        if (!normalizedCurrency.equals(
                paymentAttempt.getCurrency())) {
            throw new IllegalArgumentException(
                    "Refund currency must match payment currency"
            );
        }

        if (idempotencyKey == null ||
                idempotencyKey.isBlank() ||
                idempotencyKey.length() > 255) {
            throw new IllegalArgumentException(
                    "Valid refund idempotency key is required"
            );
        }

        this.paymentAttempt = paymentAttempt;
        this.amountMinor = amountMinor;
        this.currency = normalizedCurrency;
        this.idempotencyKey = idempotencyKey;

        this.refundId = UUID.randomUUID().toString();
        this.status = RefundStatus.RESERVED;

        this.createdAt = LocalDateTime.now(ZoneOffset.UTC);
        this.updatedAt = this.createdAt;
    }


    /*
     * Claim a reserved refund for gateway submission.
     *
     * A second worker must not submit an already
     * claimed refund again.
     */
    public boolean claimSubmission() {

        if (status != RefundStatus.RESERVED) {
            return false;
        }

        status = RefundStatus.SUBMITTING;
        touch();

        return true;
    }

    /*
     * Razorpay has acknowledged the refund.
     * The refund is not necessarily complete.
     */
    public void markPending(String providerRefundId) {

        requireProviderRefundId(providerRefundId);

        if (status != RefundStatus.SUBMITTING
                && status != RefundStatus.UNKNOWN
                && status != RefundStatus.PENDING) {
            throw new IllegalStateException(
                    "Cannot mark refund PENDING from " + status
            );
        }

        assignProviderRefundId(providerRefundId);

        status = RefundStatus.PENDING;
        touch();
    }

    /*
     * A timeout or ambiguous provider response.
     *
     * The reserved amount remains unavailable
     * for other refunds.
     */
    public void markUnknown() {

        if (status == RefundStatus.UNKNOWN) {
            return;
        }

        if (status != RefundStatus.SUBMITTING
                && status != RefundStatus.PENDING) {
            throw new IllegalStateException(
                    "Cannot mark refund UNKNOWN from " + status
            );
        }

        status = RefundStatus.UNKNOWN;
        touch();
    }

    /*
     * Refund success must be confirmed using
     * trusted provider information.
     */
    public void markSucceeded(String providerRefundId) {

        requireProviderRefundId(providerRefundId);

        if (status == RefundStatus.SUCCEEDED) {

            if (providerRefundId.equals(this.providerRefundId)) {
                return;
            }

            throw new IllegalStateException(
                    "Refund already succeeded with another provider ID"
            );
        }

        if (status != RefundStatus.SUBMITTING
                && status != RefundStatus.PENDING
                && status != RefundStatus.UNKNOWN) {
            throw new IllegalStateException(
                    "Cannot mark refund SUCCEEDED from " + status
            );
        }

        assignProviderRefundId(providerRefundId);

        status = RefundStatus.SUCCEEDED;
        touch();
    }

    /*
     * Call this only after definitive provider
     * confirmation that the refund failed.
     *
     * Never use this method merely because
     * a network request timed out.
     */
    public void markFailed() {

        if (status == RefundStatus.FAILED) {
            return;
        }

        if (status != RefundStatus.SUBMITTING
                && status != RefundStatus.PENDING
                && status != RefundStatus.UNKNOWN) {
            throw new IllegalStateException(
                    "Cannot mark refund FAILED from " + status
            );
        }

        status = RefundStatus.FAILED;
        touch();
    }

    private void requireProviderRefundId(String value) {

        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(
                    "Provider refund ID is required"
            );
        }

        if (value.length() > 255) {
            throw new IllegalArgumentException(
                    "Provider refund ID is too long"
            );
        }
    }

    private void assignProviderRefundId(String value) {

        if (providerRefundId != null
                && !providerRefundId.equals(value)) {
            throw new IllegalStateException(
                    "Conflicting provider refund ID"
            );
        }

        providerRefundId = value;
    }

    private void touch() {
        updatedAt = LocalDateTime.now(ZoneOffset.UTC);
    }


    public Long getId() {
        return id;
    }

    public String getRefundId() {
        return refundId;
    }

    public PaymentAttempt getPaymentAttempt() {
        return paymentAttempt;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public long getAmountMinor() {
        return amountMinor;
    }

    public String getCurrency() {
        return currency;
    }

    public String getProviderRefundId() {
        return providerRefundId;
    }

    public RefundStatus getStatus() {
        return status;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }
}
