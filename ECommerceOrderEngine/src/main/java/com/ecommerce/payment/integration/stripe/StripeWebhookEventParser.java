
package com.ecommerce.payment.integration.stripe;

import com.ecommerce.payment.integration.*;


import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import com.stripe.model.Event;

import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;

@Component
public class StripeWebhookEventParser {

    private final StripeWebhookVerifier verifier;
    private final JsonMapper jsonMapper;

    public StripeWebhookEventParser(
            StripeWebhookVerifier verifier,
            JsonMapper jsonMapper) {

        this.verifier = verifier;
        this.jsonMapper = jsonMapper;
    }

    public VerifiedPaymentEvent parseCapturedPayment(
            byte[] rawPayload,
            String signatureHeader) {

        if (rawPayload == null || rawPayload.length == 0) {
            throw new SecurityException(
                    "Stripe webhook payload is missing"
            );
        }

        String payload = new String(
                rawPayload,
                StandardCharsets.UTF_8
        );

        // Verify the original payload before trusting its contents.
        Event verifiedEvent = verifier.verify(
                payload,
                signatureHeader
        );

        try {
            JsonNode root = jsonMapper.readTree(payload);

            String eventId = requiredText(root, "id");
            String eventType = requiredText(root, "type");

            if (!eventId.equals(verifiedEvent.getId())
                    || !eventType.equals(verifiedEvent.getType())) {
                throw new SecurityException(
                        "Verified Stripe event identity mismatch"
                );
            }

            if (!"checkout.session.completed".equals(eventType)
                    && !"checkout.session.async_payment_succeeded"
                    .equals(eventType)) {

                throw new IllegalArgumentException(
                        "Unsupported Stripe webhook event: " + eventType
                );
            }

            JsonNode session = root.path("data").path("object");

            if (!session.isObject()
                    || !"checkout.session".equals(
                    requiredText(session, "object"))) {

                throw new IllegalArgumentException(
                        "Stripe event is not a Checkout Session"
                );
            }

            if (!"payment".equals(requiredText(session, "mode"))
                    || !"paid".equals(
                    requiredText(session, "payment_status"))) {

                throw new IllegalStateException(
                        "Stripe Checkout Session is not paid"
                );
            }

            String sessionId = requiredText(session, "id");
            String paymentIntentId =
                    requiredText(session, "payment_intent");

            if (!sessionId.startsWith("cs_")
                    || !paymentIntentId.startsWith("pi_")) {

                throw new IllegalArgumentException(
                        "Invalid Stripe session or PaymentIntent ID"
                );
            }

            JsonNode amountNode = session.path("amount_total");

            if (!amountNode.isIntegralNumber()
                    || !amountNode.canConvertToLong()) {

                throw new IllegalArgumentException(
                        "Invalid Stripe session amount"
                );
            }

            long amountMinor = amountNode.longValue();
            String currency = requiredText(session, "currency");

            // Must match our checkout metadata contract.
            JsonNode metadata = session.path("metadata");

            if (requiredText(metadata, "attemptId").isBlank()
                    || requiredText(metadata, "orderId").isBlank()) {

                throw new IllegalArgumentException(
                        "Stripe checkout metadata is missing"
                );
            }

            return new VerifiedPaymentEvent(
                    PaymentProvider.STRIPE,
                    eventId,
                    eventType,
                    sessionId,
                    paymentIntentId,
                    amountMinor,
                    currency,
                    PaymentStatus.CAPTURED
            );

        } catch (tools.jackson.core.JacksonException ex) {
            throw new IllegalArgumentException(
                    "Invalid Stripe webhook JSON",
                    ex
            );
        }
    }

    private String requiredText(
            JsonNode node,
            String fieldName) {

        JsonNode value = node.path(fieldName);

        if (!value.isTextual()
                || value.textValue().isBlank()) {

            throw new IllegalArgumentException(
                    "Missing or invalid Stripe field: " + fieldName
            );
        }

        return value.textValue();
    }
}
