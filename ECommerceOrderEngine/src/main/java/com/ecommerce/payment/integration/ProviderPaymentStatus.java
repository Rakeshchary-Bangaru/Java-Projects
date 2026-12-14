package com.ecommerce.payment.integration;

public record ProviderPaymentStatus(String providerPaymentId , PaymentStatus status , long amountMinor , String currency){

}