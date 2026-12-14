package com.ecommerce.payment.integration.razorpay;

import com.ecommerce.payment.integration.*;
import com.razorpay.Order;
import com.razorpay.RazorpayClient;
import com.razorpay.RazorpayException;
import org.json.JSONObject;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.Map;

@Component
public class RazorpayPaymentGateway implements PaymentGateway{
    private final String keyId;
    private final String keySecret;

    public RazorpayPaymentGateway(@Value("${payment.razorpay.key-id:}") String keyId,
                                  @Value("${payment.razorpay.key-secret:}") String keySecret){
        this.keyId = keyId;
        this.keySecret = keySecret;

    }

    @Override
    public PaymentProvider provider(){
        return PaymentProvider.RAZORPAY;
    }

    @Override
    public CheckoutSession createCheckout(CheckoutCommand command){
        validateConfiguration();

        if(command == null
           || command.orderId() <= 0
           || command.amountMinor() <= 0
           || command.attemptId() == null
        || command.attemptId().isBlank()
        || command.idempotencyKey() == null
        || command.idempotencyKey().isBlank()
        || command.currency() == null){
            throw new IllegalArgumentException("Invalid Razorpay chekout command");
        }

        String currency = command.currency()
                .toUpperCase(Locale.ROOT);

        if(!"INR".equals(currency)){
            throw new IllegalArgumentException("Only INR is enabled for Razorpay");
        }

        try{
            RazorpayClient client = new RazorpayClient(keyId,keySecret);

            JSONObject request = new JSONObject();

            request.put("amount" , command.amountMinor());
            request.put("currency",currency);
            String receipt = "pa-" + command.attemptId();

            if (receipt.length() > 40) {
                throw new IllegalArgumentException(
                        "Razorpay receipt exceeds 40 characters"
                );
            }

            request.put("receipt", receipt);
            request.put("partial_payment" , false);

            JSONObject notes = new JSONObject();

            notes.put("attemptId" , command.attemptId());
            notes.put("orderId" , String.valueOf(command.orderId()));

            request.put("notes" , notes);

            Order order = client.orders.create(request);

            String razorpayOrderId = order.get("id");

            return new CheckoutSession(PaymentProvider.RAZORPAY, razorpayOrderId,null,keyId,Map.of("orderId" , razorpayOrderId,"amount" , String.valueOf(command.amountMinor()),"currency" , currency));
        }
        catch(RazorpayException e){
            throw new IllegalStateException("Razorpay order creation failed", e);
        }
    }


    public CheckoutSession resumeCheckout(
            CheckoutCommand command,
            String providerOrderId
    ) {
        validateConfiguration();

        if (command == null
                || command.amountMinor() <= 0
                || !"INR".equalsIgnoreCase(command.currency())
                || providerOrderId == null
                || !providerOrderId.startsWith("order_")) {
            throw new IllegalArgumentException(
                    "Invalid Razorpay checkout recovery request"
            );
        }

        return new CheckoutSession(
                PaymentProvider.RAZORPAY,
                providerOrderId,
                null,
                keyId,
                Map.of(
                        "orderId", providerOrderId,
                        "amount", String.valueOf(command.amountMinor()),
                        "currency", "INR"
                )
        );
    }


    @Override
    public ProviderPaymentStatus getPaymentStatus(String providerPaymentId){
        validateConfiguration();

        if(providerPaymentId == null || !providerPaymentId.startsWith("order_")){
            throw new IllegalArgumentException("Valid Razorpay Order Id is required");
        }

        try{
            RazorpayClient client  = new RazorpayClient(keyId,keySecret);

            Order order = client.orders.fetch(providerPaymentId);

            String status = order.get("status");

            long amount = order.toJson().getLong("amount");

            String currency = order.get("currency");

            PaymentStatus paymentStatus = switch(status){
                case "paid" -> PaymentStatus.CAPTURED;
                case "attempted" -> PaymentStatus.PENDING;
                case "created" -> PaymentStatus.CREATED;

                default -> PaymentStatus.PENDING;
            };

            return new ProviderPaymentStatus(
                    providerPaymentId,
                    paymentStatus,
                    amount,
                    currency
            );
        }
        catch(RazorpayException e){
            throw new IllegalStateException("Razorpay order status lookup failed" , e);
        }
    }

    private void validateConfiguration(){
        if(keyId == null || keyId.isBlank() || keySecret == null || keySecret.isBlank()){
            throw new IllegalStateException("Razorpay credentials are not configured");
        }
    }

}