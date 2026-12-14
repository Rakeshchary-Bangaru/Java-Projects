
package com.ecommerce.payment.integration.razorpay;

import com.ecommerce.payment.integration.*;

import org.json.JSONException;
import org.json.JSONObject;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;

@Component
public class RazorpayWebhookEventParser {

    private final RazorpayWebhookVerifier verifier;

    public RazorpayWebhookEventParser(
            RazorpayWebhookVerifier verifier) {
        this.verifier = verifier;
    }

    public VerifiedPaymentEvent parseCapturedPayment(
            byte[] rawPayload,
            String signature,
            String eventId) {

        // Always verify before reading provider data.
        verifier.verify(rawPayload, signature);

        if (eventId == null || eventId.isBlank()) {
            throw new SecurityException(
                    "Razorpay event ID is missing"
            );
        }

        try {
            JSONObject root = new JSONObject(
                    new String(
                            rawPayload,
                            StandardCharsets.UTF_8
                    )
            );

            String eventType = root.getString("event");

            if (!"payment.captured".equals(eventType)) {
                throw new IllegalArgumentException(
                        "Unsupported Razorpay webhook event: "
                                + eventType
                );
            }

            JSONObject payment = root
                    .getJSONObject("payload")
                    .getJSONObject("payment")
                    .getJSONObject("entity");

            if (!"captured".equals(
                    payment.getString("status"))) {
                throw new IllegalArgumentException(
                        "Razorpay payment is not captured"
                );
            }

            String paymentId = payment.getString("id");
            String orderId = payment.getString("order_id");
            long amount = payment.getLong("amount");
            String currency = payment.getString("currency");

            return new VerifiedPaymentEvent(
                    PaymentProvider.RAZORPAY,
                    eventId,
                    eventType,
                    orderId,
                    paymentId,
                    amount,
                    currency,
                    PaymentStatus.CAPTURED
            );

        } catch (JSONException ex) {
            throw new IllegalArgumentException(
                    "Invalid Razorpay webhook JSON",
                    ex
            );
        }
    }


    public VerifiedPaymentEvent parseFailedPayment(
            byte[] rawPayload,
            String signature,
            String eventId) {

        verifier.verify(rawPayload, signature);

        if (eventId == null || eventId.isBlank()) {
            throw new SecurityException(
                    "Razorpay event ID is missing"
            );
        }

        try {
            JSONObject root = new JSONObject(
                    new String(rawPayload, StandardCharsets.UTF_8)
            );

            if (!"payment.failed".equals(root.getString("event"))) {
                throw new IllegalArgumentException(
                        "Expected payment.failed event"
                );
            }

            JSONObject payment = root
                    .getJSONObject("payload")
                    .getJSONObject("payment")
                    .getJSONObject("entity");

            if (!"failed".equals(payment.getString("status"))) {
                throw new IllegalArgumentException(
                        "Payment status must be failed"
                );
            }

            String paymentId = payment.getString("id");
            String orderId = payment.getString("order_id");
            long amount = payment.getLong("amount");
            String currency = payment.getString("currency");

            if (!paymentId.startsWith("pay_")
                    || !orderId.startsWith("order_")
                    || amount <= 0
                    || currency.isBlank()) {

                throw new IllegalArgumentException(
                        "Invalid failed payment details"
                );
            }

            return new VerifiedPaymentEvent(
                    PaymentProvider.RAZORPAY,
                    eventId,
                    "payment.failed",
                    orderId,
                    paymentId,
                    amount,
                    currency,
                    PaymentStatus.FAILED
            );

        } catch (JSONException ex) {
            throw new IllegalArgumentException(
                    "Invalid Razorpay payment.failed payload",
                    ex
            );
        }
    }

}
