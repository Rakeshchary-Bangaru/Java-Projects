package com.ecommerce.model;

import com.ecommerce.payment.integration.PaymentProvider;
import com.ecommerce.payment.integration.WebhookProcessingStatus;

import jakarta.persistence.*;
import org.springframework.cglib.core.Local;

import java.time.LocalDateTime;
import java.time.ZoneOffset;

@Entity
@Table(
        name = "payment_webhook_events",
        uniqueConstraints = @UniqueConstraint(
                name ="uk_payment_webhook_provider_event",
                columnNames = {"provider" , "provider_event_id"}
        )
)
public class PaymentWebhookEvent{
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(name="provider" , nullable = false , length = 20)
    private PaymentProvider provider;

    @Column(
            name = "provider_event_id",
            nullable = false,
            length = 255
    )
    private String providerEventId;

    @Column(name = "event_type" , nullable = false,length=150)
    private String eventType;

    @Enumerated(EnumType.STRING)
    @Column(
            name = "processing_status",
            nullable = false,
            length = 20
    )
    private WebhookProcessingStatus processingStatus;

    @Column(name="received_at" , nullable = false)
    private LocalDateTime receivedAt;

    @Column(name="processed_at")
    private LocalDateTime processedAt;

    protected PaymentWebhookEvent(){

    }

    public PaymentWebhookEvent(
            PaymentProvider provider,
            String providerEventId,
            String eventType

    ){
        if(provider == null){
            throw new IllegalArgumentException("Payment provider is required");
        }

        if(providerEventId == null ||
            providerEventId.isBlank() ||
                providerEventId.length() > 255
        ){
            throw new IllegalArgumentException("Valid webhook event ID is required");
        }

        if(eventType == null ||
            eventType.isBlank() ||
                eventType.length() > 150
        ){
            throw new IllegalArgumentException("Valid webhook event type is required");
        }

        this.provider = provider;
        this.providerEventId = providerEventId;
        this.eventType = eventType;
        this.processingStatus = WebhookProcessingStatus.RECEIVED;

        this.receivedAt = LocalDateTime.now(ZoneOffset.UTC);
    }

    public void markProcessed(){
        if(processingStatus == WebhookProcessingStatus.PROCESSED){
            return ;
        }

        this.processingStatus = WebhookProcessingStatus.PROCESSED;
        this.processedAt = LocalDateTime.now(ZoneOffset.UTC);
    }

    public Long getId() {
        return id;
    }

    public PaymentProvider getProvider() {
        return provider;
    }

    public String getProviderEventId() {
        return providerEventId;
    }

    public String getEventType() {
        return eventType;
    }

    public WebhookProcessingStatus getProcessingStatus() {
        return processingStatus;
    }

    public LocalDateTime getReceivedAt() {
        return receivedAt;
    }

    public LocalDateTime getProcessedAt() {
        return processedAt;
    }
}
