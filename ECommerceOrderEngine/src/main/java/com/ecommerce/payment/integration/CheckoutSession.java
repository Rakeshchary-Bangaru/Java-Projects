package com.ecommerce.payment.integration;

import java.util.Map;

public record CheckoutSession(PaymentProvider provider , String providerOrderId, String checkoutUrl, String publicKey, Map<String,String> checkoutData){

}