package com.ecommerce.payment.integration.razorpay;

import com.razorpay.Order;
import com.razorpay.RazorpayClient;
import com.razorpay.RazorpayException;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class RazorpayOrderLookup{
    private final String keyId;
    private final String keySecret;

    public RazorpayOrderLookup(
            @Value("${payment.razorpay.key-id:}")
            String keyId,
            @Value("${payment.razorpay.key-secret:}")
            String keySecret){
        this.keyId = keyId;
        this.keySecret = keySecret;
    }

    public Order retrieve(String providerOrderId) throws RazorpayException{
        if(keyId == null || keySecret.isBlank()){
            throw new IllegalStateException("Razorpay credentials are not configured");
        }

        if(providerOrderId == null || !providerOrderId.startsWith("order_")){
            throw new IllegalArgumentException("Valid Razorpay Order ID is required");
        }

        RazorpayClient client = new RazorpayClient(keyId,keySecret);

        return client.orders.fetch(providerOrderId);
    }

}