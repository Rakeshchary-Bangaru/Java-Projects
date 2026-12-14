package com.ecommerce.payment.integration;

import com.stripe.exception.StripeException;
import com.stripe.model.checkout.Session;
import com.stripe.net.RequestOptions;

import okhttp3.Request;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class StripeSessionLookup{
    private final String secretKey;

    public StripeSessionLookup(
            @Value("${payment.stripe.secret-key:}")
            String secretKey
    ){
        this.secretKey = secretKey;
    }

    public Session retrieve(String sessionId) throws StripeException{


        if (secretKey == null || secretKey.isBlank()) {
            throw new IllegalStateException(
                    "Stripe secret key is not configured"
            );
        }

        if (sessionId == null || sessionId.isBlank()) {
            throw new IllegalArgumentException(
                    "Stripe Checkout Session ID is required"
            );
        }

        RequestOptions options = RequestOptions.builder()
                .setApiKey(secretKey)
                .build();

        return Session.retrieve(sessionId,options);
    }
}