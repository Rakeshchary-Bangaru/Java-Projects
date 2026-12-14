package com.ecommerce.payment.integration.razorpay;

import com.stripe.param.tax.RegistrationCreateParams;
import org.apache.commons.codec.binary.Hex;
import org.aspectj.bridge.Message;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

@Component
public class RazorpayWebhookVerifier{

    private final String webhookSecret;

    public RazorpayWebhookVerifier(
            @Value("${payment.razorpay.webhook-secret:}")
            String webhookSecret
    ){
        this.webhookSecret = webhookSecret;
    }

    public void verify(
            byte[] rawPayload,
            String signatureHeader
    ){

        if(webhookSecret == null || webhookSecret.isBlank()){
            throw new IllegalStateException("Razorpay webhook secret is not configured");
        }

        if(rawPayload == null ||
            rawPayload.length == 0 ||
                signatureHeader == null ||
                !signatureHeader.matches("[0-9a-fA-F]{64}")
        ){
            throw new SecurityException("Invalid Razorpay webhook payload or signature");
        }

        try{
            Mac mac = Mac.getInstance("HmacSHA256");

            SecretKeySpec key = new SecretKeySpec(
                    webhookSecret.getBytes(StandardCharsets.UTF_8),
                    "HmacSHA256"
            );

            mac.init(key);
            byte[] expectedSignature = mac.doFinal(rawPayload);

            byte[] receivedSignature = HexFormat.of().parseHex(signatureHeader);

            if(!MessageDigest.isEqual(
                    expectedSignature,
                    receivedSignature
            )){
                throw new SecurityException("Razorpay webhook signature mismatch");
            }
        }
        catch(SecurityException ex){
            throw ex;
        }
        catch(Exception ex){
            throw new IllegalStateException("Razorpay signature verification unavailable",ex);
        }
    }

}