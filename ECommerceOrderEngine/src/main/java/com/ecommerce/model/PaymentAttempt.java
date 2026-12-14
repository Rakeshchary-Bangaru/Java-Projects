package com.ecommerce.model;

import com.ecommerce.payment.integration.CheckoutSession;
import com.ecommerce.payment.integration.PaymentProvider;
import com.ecommerce.payment.integration.PaymentStatus;
import com.ecommerce.payment.integration.CheckoutCreationStatus;


import jakarta.persistence.*;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Locale;
import java.util.UUID;



@Entity
@Table(name="payment_attempts")
public class PaymentAttempt{

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private long id;

    @Column(name = "attempt_id" , nullable = false , unique = true,length = 36)
    private String attemptId;

    @ManyToOne(fetch = FetchType.LAZY , optional = false)
    @JoinColumn(name = "order_id" , nullable = false)
    private Order order;

    @Enumerated(EnumType.STRING)
    @Column(name="provider" , nullable = false , length = 20)
    private PaymentProvider provider;

    @Column(name = "idempotency_key" , nullable = false,length = 255)
    private String idempotencyKey;

    @Column(name = "provider_order_id" , length = 255)
    private String providerOrderId;

    @Column(name="provider_payment_id" , length = 255)
    private String providerPaymentId;

    @Column(name = "amount_minor" , nullable = false)
    private long amountMinor;

    @Column(name = "currency" , nullable = false , length = 3)
    private String currency;

    @Enumerated(EnumType.STRING)
    @Column(name = "status" , nullable = false , length = 30)
    private PaymentStatus status;

    @Column(name="created_at" , nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at" , nullable = false)
    private LocalDateTime updatedAt;

    @Enumerated(EnumType.STRING)
    @Column(
            name = "checkout_creation_status",
            nullable = false,
            length = 20
    )
    private CheckoutCreationStatus checkoutCreationStatus;

    @Column(name = "checkout_claimed_at")
    private LocalDateTime checkoutClaimedAt;

    protected PaymentAttempt(){

    }

    public PaymentAttempt(Order order , PaymentProvider provider , long amountMinor , String currency){
        if(order == null || provider == null){
            throw new IllegalArgumentException("Order and payment provider are required");
        }

        if(amountMinor <= 0){
            throw new IllegalArgumentException("Payment amount must be positive");
        }

        if(currency == null || !currency.matches("[A-Za-z]{3}")){
            throw new IllegalArgumentException("Valid currency is required");
        }

        this.order = order;
        this.provider = provider;
        this.amountMinor = amountMinor;
        this.currency = currency.toUpperCase(Locale.ROOT);
        this.attemptId = UUID.randomUUID().toString();
        this.idempotencyKey = "checkout-" + this.attemptId;
        this.status = PaymentStatus.CREATED;

        this.createdAt = LocalDateTime.now(ZoneOffset.UTC);
        this.updatedAt = this.createdAt;
        this.checkoutCreationStatus = CheckoutCreationStatus.NOT_STARTED;

    }

    public void markPending(String providerOrderId){
        if(providerOrderId == null || providerOrderId.isBlank()){
            throw new IllegalArgumentException("Provider order ID is required");
        }

        if(status != PaymentStatus.CREATED){
            throw new IllegalStateException("Attempt must be CREATED");
        }

        this.providerOrderId = providerOrderId;
        this.status = PaymentStatus.PENDING;
        touch();
    }

    public void markCaptured(String providerPaymentId){
        if(providerPaymentId == null || providerPaymentId.isBlank()){
            throw new IllegalArgumentException("Provider payment ID is required");
        }

        if (status == PaymentStatus.CAPTURED) {
            if(providerPaymentId.equals(this.providerPaymentId)){
                return;
            }
            throw new IllegalStateException("Attempt already captured with another payment ID");
        }

        if(status != PaymentStatus.PENDING && status != PaymentStatus.AUTHORIZED){
            throw new IllegalStateException("Attempt cannot be captured from " + status);
        }

        this.providerPaymentId = providerPaymentId;
        this.status = PaymentStatus.CAPTURED;
        touch();
    }

    public void markFailed(){
        if(status == PaymentStatus.FAILED){
            return;
        }

        if( status != PaymentStatus.CREATED && status != PaymentStatus.PENDING && status != PaymentStatus.AUTHORIZED){
            throw new IllegalStateException("Cannot mark payment failed from " + status);
        }

        this.status = PaymentStatus.FAILED;
        touch();
    }

    public boolean claimCheckoutCreation(){
        if(status != PaymentStatus.CREATED){
            return false;
        }
        if(checkoutCreationStatus != CheckoutCreationStatus.NOT_STARTED){
            return false;
        }

        this.checkoutCreationStatus = CheckoutCreationStatus.IN_PROGRESS;

        this.checkoutClaimedAt = LocalDateTime.now(ZoneOffset.UTC);

        touch();

        return true;
    }

    public void completeCheckoutCreation(String providerOrderId){
        if(providerOrderId == null || providerOrderId.isBlank()){
            throw new IllegalArgumentException("Provider checkout ID is required");
        }

        if(checkoutCreationStatus == CheckoutCreationStatus.COMPLETED){
            if(providerOrderId.equals(this.providerOrderId)){
                return;
            }

            throw new IllegalStateException("Checkout already completed with another provider ID");
        }

        if(checkoutCreationStatus != CheckoutCreationStatus.IN_PROGRESS && checkoutCreationStatus != CheckoutCreationStatus.UNKNOWN){
            throw new IllegalStateException("Checkout cannot be completed from " + checkoutCreationStatus);
        }

        if(status != PaymentStatus.CREATED){
            throw new IllegalStateException("Payment attempt must be CREATED");
        }

        if(this.providerOrderId != null && !this.providerOrderId.equals(providerOrderId)){
            throw new IllegalStateException("Conflicting provider checkout ID");
        }

        this.providerOrderId = providerOrderId;
        this.checkoutCreationStatus = CheckoutCreationStatus.COMPLETED;
        this.status = PaymentStatus.PENDING;

        touch();
    }


    public void markCheckoutCreationUnknown(){
        if(checkoutCreationStatus == CheckoutCreationStatus.UNKNOWN){
            return;
        }

        if(checkoutCreationStatus != CheckoutCreationStatus.IN_PROGRESS){
            throw new IllegalStateException("Cannot mark checkout creation UNKNOWN from " + checkoutCreationStatus);
        }

        this.checkoutCreationStatus = CheckoutCreationStatus.UNKNOWN;

        touch();
    }

    public void markCheckoutCreationFailed(){
        if(checkoutCreationStatus == CheckoutCreationStatus.FAILED && status == PaymentStatus.FAILED){
            return;
        }

        if(status != PaymentStatus.CREATED){
            throw new IllegalStateException("Payment attempt must be CREATED");
        }

        if(checkoutCreationStatus != CheckoutCreationStatus.IN_PROGRESS){
            throw new IllegalStateException("Checkout must be IN_PROGRESS");
        }

        if(providerOrderId != null || providerPaymentId != null){
            throw new IllegalStateException("Provider identifiers already exist");
        }

        checkoutCreationStatus = CheckoutCreationStatus.FAILED;
        status = PaymentStatus.FAILED;

        touch();
    }

    private void touch(){
        this.updatedAt = LocalDateTime.now(ZoneOffset.UTC);
    }

    public long getId() {
        return id;
    }

    public String getAttemptId() {
        return attemptId;
    }

    public Order getOrder() {
        return order;
    }

    public PaymentProvider getProvider() {
        return provider;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public String getProviderOrderId() {
        return providerOrderId;
    }

    public String getProviderPaymentId() {
        return providerPaymentId;
    }

    public long getAmountMinor() {
        return amountMinor;
    }

    public String getCurrency() {
        return currency;
    }

    public PaymentStatus getStatus() {
        return status;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public CheckoutCreationStatus getCheckoutCreationStatus() {
        return checkoutCreationStatus;
    }

    public LocalDateTime getCheckoutClaimedAt() {
        return checkoutClaimedAt;
    }
}