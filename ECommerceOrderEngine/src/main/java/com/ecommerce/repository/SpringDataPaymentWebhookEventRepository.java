package com.ecommerce.repository;

import com.ecommerce.model.PaymentWebhookEvent;
import com.ecommerce.payment.integration.PaymentProvider;

import com.ecommerce.payment.integration.WebhookProcessingStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface SpringDataPaymentWebhookEventRepository
   extends JpaRepository<PaymentWebhookEvent , Long>{
    Optional<PaymentWebhookEvent> findByProviderAndProviderEventId(PaymentProvider provider, String providerEventId);

    boolean existsByProviderAndProviderEventId(
            PaymentProvider provider,
            String providerEventId
    );


    boolean existsByProviderAndProviderEventIdAndProcessingStatus(
            PaymentProvider provider,
            String providerEventId,
            WebhookProcessingStatus processingStatus
    );

}