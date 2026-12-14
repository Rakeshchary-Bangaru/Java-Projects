package com.ecommerce.service;

import com.ecommerce.payment.integration.PaymentProvider;
import com.ecommerce.payment.integration.PaymentStatus;
import com.ecommerce.payment.integration.VerifiedPaymentEvent;
import com.razorpay.Payment;
import com.razorpay.RazorpayClient;
import com.razorpay.RazorpayException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.UUID;

@Service
public class RazorpayPaymentReconciliationService{
    private final String keyId;
    private final String keySecret;
    private final VerifiedPaymentReconciliationService reconciliationService;

    public RazorpayPaymentReconciliationService(
            @Value("${payment.razorpay.key-id:}") String keyId,
            @Value("${payment.razorpay.key-secret:}") String keySecret,
            VerifiedPaymentReconciliationService reconciliationService){
        this.keyId = keyId;
        this.keySecret = keySecret;
        this.reconciliationService = reconciliationService;

    }

    public void reconcile(long applicationOrderId , String paymentId){
        if(applicationOrderId <= 0
            || paymentId == null
                || !paymentId.matches("pay_[A-Za-z0-9]+")
        ){
            throw new IllegalArgumentException("Valid application order ID and Razorpay payment ID");
        }

        if(keyId == null || !keyId.startsWith("rzp_test_")
            || keySecret == null || keySecret.isBlank()
        ){
            throw new IllegalStateException("This reconciliation operation requires Razorpay Test Mode");
        }

        try{

            Payment payment = fetchPayment(paymentId);

            String verifiedPaymentId = payment.get("id");
            String providerOrderId = payment.get("order_id");
            String status =payment.get("status");
            long amountMinor = payment.toJson().getLong("amount");
            String currency = payment.get("currency");
            boolean captured = payment.toJson()
                    .optBoolean("captured" , false);

            if(!paymentId.equals(verifiedPaymentId)
                || providerOrderId == null
                    || !providerOrderId.startsWith("order_")
                    || !"captured".equals(status)
                    || !captured
                    || amountMinor <= 0
                    || !"INR".equalsIgnoreCase(currency)
            ){
                throw new IllegalStateException("Razorpay payment verification failed");
            }

            VerifiedPaymentEvent verified = new VerifiedPaymentEvent(
                    PaymentProvider.RAZORPAY,
                    "reconciliation-" + UUID.randomUUID(),
                    "payment.captured",
                    providerOrderId,
                    verifiedPaymentId,
                    amountMinor,
                    currency,
                    PaymentStatus.CAPTURED
            );

            reconciliationService.applyCapturedPayment(applicationOrderId,verified);
        }
        catch(RazorpayException ex){
            throw new IllegalStateException("Unable to fetch Razorpay payment ",ex);
        }
    }

    Payment fetchPayment(String paymentId)
            throws RazorpayException {

        RazorpayClient client =
                new RazorpayClient(keyId, keySecret);

        return client.payments.fetch(paymentId);
    }
}