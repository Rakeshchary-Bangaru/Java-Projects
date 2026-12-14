package com.ecommerce.payment.integration;

public record CheckoutCommand(String attemptId,long orderId,long amountMinor , String currency, String idempotencyKey){

}
