package com.ecommerce.payment.integration.stripe;

import com.stripe.model.Event;
import com.stripe.net.Webhook;

import org.springframework.beans.factory.annotation.Value;
import  org.springframework.stereotype.Component;

@Component
public class StripeWebhookVerifier{
    private final String webhookSecret;

    public StripeWebhookVerifier(
            @Value("${payment.stripe.webhook-secret:}")
            String webhookSecret
    ){
        this.webhookSecret = webhookSecret;
    }

    public Event verify(
            String rawPayload,
            String signatureHeader
    ){
        if(webhookSecret == null || webhookSecret.isBlank()){
            throw new IllegalStateException("Stripe webhook secret is not configured");
        }

        if(rawPayload == null
            || rawPayload.isBlank()
                ||  signatureHeader == null
                || signatureHeader.isBlank()
        ){
            throw new SecurityException("Stripe webhook payload or signature is missing");
        }

        try{
            return Webhook.constructEvent(
                    rawPayload,
                    signatureHeader,
                    webhookSecret
            );
        }
        catch(Exception ex){
            throw new SecurityException("Stripe webhook verification failed" , ex);
        }
    }
}